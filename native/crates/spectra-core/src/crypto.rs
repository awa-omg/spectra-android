
use age::secrecy::{ExposeSecret, SecretString};
use anyhow::{Context, Result, anyhow, bail};
use ed25519_dalek::{Signature, Signer, SigningKey, VerifyingKey};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};

const SIG_CONTEXT: &[u8] = b"spectra-msg-v1";
const DERIVE_CONTEXT: &[u8] = b"spectra-age-pq-v1";

pub const MAX_MESSAGE_BYTES: usize = 16 * 1024;

pub const MAX_RECIPIENT_LEN: usize = 4096;

pub const MAX_IDENTITY_TEXT: usize = 64 * 1024;

#[derive(Clone)]
pub enum AgeIdentity {

    Pq(age::pq::Identity),

    Classic(age::x25519::Identity),
}

impl AgeIdentity {

    pub fn parse(text: &str) -> Result<Self> {
        if text.len() > MAX_IDENTITY_TEXT {
            bail!("that is too long to be an age key");
        }
        let lines: Vec<&str> = text
            .lines()
            .map(str::trim)
            .filter(|l| !l.is_empty() && !l.starts_with('#'))
            .collect();
        let line = match lines.as_slice() {
            [] => bail!("no key found. Paste the line that starts with AGE-SECRET-KEY-"),
            [one] => *one,
            _ => bail!(
                "found {} lines. Paste exactly one AGE-SECRET-KEY- line",
                lines.len()
            ),
        };
        let upper = line.to_ascii_uppercase();
        if upper.starts_with("AGE-PLUGIN-") {
            bail!(
                "plugin keys (hardware tokens and similar) aren't supported yet. Use a key from age-keygen"
            );
        }
        if line.starts_with("age1") {
            bail!(
                "that is a public key (recipient). Spectra needs the secret key, the line that starts with AGE-SECRET-KEY-"
            );
        }
        if upper.starts_with("AGE-SECRET-KEY-PQ-1") {
            return line
                .parse()
                .map(Self::Pq)
                .map_err(|e| anyhow!("not a valid age key: {e}"));
        }
        if upper.starts_with("AGE-SECRET-KEY-1") {
            return line
                .parse()
                .map(Self::Classic)
                .map_err(|e| anyhow!("not a valid age key: {e}"));
        }
        bail!("not an age secret key. It should start with AGE-SECRET-KEY-")
    }

    pub fn recipient(&self) -> String {
        match self {
            Self::Pq(i) => i.to_public().to_string(),
            Self::Classic(i) => i.to_public().to_string(),
        }
    }

    pub fn is_post_quantum(&self) -> bool {
        matches!(self, Self::Pq(_))
    }

    pub fn to_secret(&self) -> SecretString {
        match self {
            Self::Pq(i) => i.to_string(),
            Self::Classic(i) => i.to_string(),
        }
    }

    fn as_dyn(&self) -> &dyn age::Identity {
        match self {
            Self::Pq(i) => i,
            Self::Classic(i) => i,
        }
    }

    fn to_recipient(&self) -> Box<dyn age::Recipient + Send> {
        match self {
            Self::Pq(i) => Box::new(i.to_public()),
            #[allow(deprecated)]
            Self::Classic(i) => Box::new(i.to_public()),
        }
    }
}

pub fn derived_identity(key: &SigningKey) -> Result<AgeIdentity> {
    let mut h = Sha256::new();
    h.update(DERIVE_CONTEXT);
    h.update(key.to_bytes());
    let seed: [u8; 32] = h.finalize().into();
    let hrp = bech32::Hrp::parse("AGE-SECRET-KEY-PQ-").expect("valid HRP");
    let s = age_core::primitives::bech32_encode(hrp, &seed).to_uppercase();
    s.parse()
        .map(AgeIdentity::Pq)
        .map_err(|e| anyhow!("could not derive age identity: {e}"))
}

pub fn age_recipient(key: &SigningKey) -> Result<String> {
    Ok(derived_identity(key)?.recipient())
}

pub fn parse_recipient(s: &str) -> Result<Box<dyn age::Recipient + Send>> {
    if s.len() > MAX_RECIPIENT_LEN {
        bail!("age recipient too long");
    }
    if s.starts_with("age1pq1") {
        let r: age::pq::Recipient = s
            .parse()
            .map_err(|e| anyhow!("invalid age recipient: {e}"))?;
        return Ok(Box::new(r));
    }
    #[allow(deprecated)]
    let r: age::x25519::Recipient = s
        .parse()
        .map_err(|e| anyhow!("invalid age recipient: {e}"))?;
    Ok(Box::new(r))
}

#[derive(Clone, Default)]
pub struct AgeKeys {

    pub current: Option<AgeIdentity>,
    pub retired: Vec<AgeIdentity>,
}

impl AgeKeys {
    pub fn decode(s: &SecretString) -> Result<Self> {
        let mut out = Self::default();
        for line in s.expose_secret().lines() {
            let line = line.trim();
            if let Some(k) = line.strip_prefix("current ") {
                out.current = Some(AgeIdentity::parse(k)?);
            } else if let Some(k) = line.strip_prefix("retired ") {
                out.retired.push(AgeIdentity::parse(k)?);
            }
        }
        Ok(out)
    }

    pub fn encode(&self) -> SecretString {
        let mut s = String::new();
        if let Some(c) = &self.current {
            s.push_str("current ");
            s.push_str(c.to_secret().expose_secret());
            s.push('\n');
        }
        for r in &self.retired {
            s.push_str("retired ");
            s.push_str(r.to_secret().expose_secret());
            s.push('\n');
        }
        SecretString::from(s)
    }

    pub fn is_empty(&self) -> bool {
        self.current.is_none() && self.retired.is_empty()
    }

    pub fn switch_to(&mut self, new: Option<AgeIdentity>) {
        let new_r = new.as_ref().map(AgeIdentity::recipient);
        if let Some(old) = self.current.take()
            && Some(old.recipient()) != new_r
        {
            self.retired.push(old);
        }
        if let Some(r) = &new_r {
            self.retired.retain(|k| &k.recipient() != r);
        }
        self.current = new;
    }
}

fn signed_bytes(recipient_pk: &[u8; 32], ciphertext: &[u8]) -> Vec<u8> {
    let mut m = SIG_CONTEXT.to_vec();
    m.extend_from_slice(recipient_pk);
    m.extend_from_slice(ciphertext);
    m
}

fn encrypt(to: &dyn age::Recipient, plaintext: &[u8]) -> Result<Vec<u8>> {
    let enc = age::Encryptor::with_recipients(std::iter::once(to))?;
    let mut out = Vec::new();
    let mut w = enc.wrap_output(&mut out)?;
    w.write_all(plaintext)?;
    w.finish()?;
    Ok(out)
}

pub struct Sealed {

    pub ciphertext: Vec<u8>,
    pub signature: [u8; 64],

    pub self_copy: Vec<u8>,
}

pub fn seal(
    sender: &SigningKey,
    own: &AgeIdentity,
    recipient_pk: &[u8; 32],
    recipient_age: &str,
    plaintext: &[u8],
) -> Result<Sealed> {
    if plaintext.len() > MAX_MESSAGE_BYTES {
        bail!("message is longer than {} KB", MAX_MESSAGE_BYTES / 1024);
    }
    let to_them = parse_recipient(recipient_age)?;
    let ciphertext = encrypt(to_them.as_ref(), plaintext)?;
    let self_copy = encrypt(own.to_recipient().as_ref(), plaintext)?;
    let signature = sender
        .sign(&signed_bytes(recipient_pk, &ciphertext))
        .to_bytes();
    Ok(Sealed {
        ciphertext,
        signature,
        self_copy,
    })
}

pub fn verify(
    sender_pk: &[u8; 32],
    recipient_pk: &[u8; 32],
    ciphertext: &[u8],
    signature: &[u8],
) -> Result<()> {
    let sig: [u8; 64] = signature.try_into().context("bad signature length")?;
    VerifyingKey::from_bytes(sender_pk)?
        .verify_strict(
            &signed_bytes(recipient_pk, ciphertext),
            &Signature::from_bytes(&sig),
        )
        .context("message signature does not match its sender")?;
    Ok(())
}

pub fn decrypt(ids: &[AgeIdentity], data: &[u8]) -> Result<Vec<u8>> {
    let d = age::Decryptor::new(data)?;
    let mut r = d
        .decrypt(ids.iter().map(AgeIdentity::as_dyn))
        .map_err(|e| match e {
            age::DecryptError::NoMatchingKeys => {
                anyhow!("none of your age keys can open this message")
            }
            e => e.into(),
        })?;
    let mut out = Vec::new();
    r.read_to_end(&mut out)?;
    Ok(out)
}

pub fn open(
    ids: &[AgeIdentity],
    sender_pk: &[u8; 32],
    recipient_pk: &[u8; 32],
    ciphertext: &[u8],
    signature: &[u8],
    readable: &[u8],
) -> Result<Vec<u8>> {
    verify(sender_pk, recipient_pk, ciphertext, signature)?;
    decrypt(ids, readable)
}
