
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Share {

    Private,

    Friends,

    Public,
}

impl Share {
    pub fn as_str(self) -> &'static str {
        match self {
            Share::Private => "private",
            Share::Friends => "friends",
            Share::Public => "public",
        }
    }
    pub fn parse(s: &str) -> Self {
        match s {
            "friends" => Share::Friends,
            "public" => Share::Public,
            _ => Share::Private,
        }
    }
    pub fn label(self) -> &'static str {
        match self {
            Share::Private => "Private",
            Share::Friends => "Friends",
            Share::Public => "Public",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Trust {
    Friend,
    Known,

    Stranger,
}

impl Trust {
    pub fn as_str(self) -> &'static str {
        match self {
            Trust::Friend => "friend",
            Trust::Known => "known",
            Trust::Stranger => "stranger",
        }
    }
    pub fn parse(s: &str) -> Self {
        match s {
            "friend" => Trust::Friend,
            "stranger" => Trust::Stranger,
            _ => Trust::Known,
        }
    }

    pub fn visible_scopes(self) -> [&'static str; 2] {
        match self {
            Trust::Friend => ["friends", "public"],
            _ => ["public", "public"],
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PeerRecord {

    pub persona: String,
    pub network: String,

    pub addr: String,
    pub nickname: String,
    pub trust: Trust,

    pub source: String,

    pub announce_ok: bool,
    pub first_seen: i64,
    pub last_seen: Option<i64>,
    pub last_error: String,

    pub age_recipient: String,

    pub name: String,
}

impl PeerRecord {

    pub fn label(&self) -> String {

        let auto = self.nickname.ends_with(".i2p") && !self.name.is_empty();
        if !self.nickname.is_empty() && !auto {
            self.nickname.clone()
        } else if !self.name.is_empty() {
            self.name.clone()
        } else {
            word_name(&self.persona)
        }
    }
}

pub const MAX_NAME: usize = 40;

pub fn clean_name(s: &str) -> String {
    let s: String = s
        .chars()
        .map(|c| {
            if c.is_control() || c.is_whitespace() {
                ' '
            } else {
                c
            }
        })

        .filter(
            |c| !matches!(*c as u32, 0x200B..=0x200F | 0x202A..=0x202E | 0x2060..=0x206F | 0xFEFF),
        )
        .collect();
    s.split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .chars()
        .take(MAX_NAME)
        .collect()
}

pub fn word_name(persona: &str) -> String {
    const ADJ: [&str; 32] = [
        "amber", "ashen", "azure", "brisk", "calm", "cedar", "coral", "dusky", "ember", "fern",
        "frosty", "gentle", "golden", "hazel", "indigo", "ivory", "jade", "keen", "lunar", "maple",
        "misty", "mossy", "noble", "ochre", "pale", "quiet", "rusty", "sage", "slate", "sunny",
        "tidal", "velvet",
    ];
    const NOUN: [&str; 32] = [
        "badger", "bison", "crane", "cricket", "deer", "dove", "falcon", "finch", "fox", "gecko",
        "hare", "heron", "ibis", "koi", "lark", "lynx", "marten", "moth", "newt", "otter", "owl",
        "panda", "plover", "quail", "raven", "robin", "seal", "swift", "tern", "toad", "wren",
        "yak",
    ];
    let b = hex::decode(persona).unwrap_or_default();
    if b.len() < 4 {
        return "unknown".into();
    }
    format!(
        "{}-{}-{}",
        ADJ[(b[0] & 31) as usize],
        NOUN[(b[1] & 31) as usize],
        &persona[4..8]
    )
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MessageState {

    Queued,
    Sent,
    Received,
}

impl MessageState {
    pub fn as_str(self) -> &'static str {
        match self {
            MessageState::Queued => "queued",
            MessageState::Sent => "sent",
            MessageState::Received => "received",
        }
    }
    pub fn parse(s: &str) -> Self {
        match s {
            "sent" => MessageState::Sent,
            "received" => MessageState::Received,
            _ => MessageState::Queued,
        }
    }
}

#[derive(Clone, Debug)]
pub struct MessageRecord {
    pub id: i64,
    pub peer: String,
    pub outgoing: bool,
    pub ciphertext: Vec<u8>,
    pub signature: Vec<u8>,

    pub self_copy: Vec<u8>,
    pub created_at: i64,
    pub state: MessageState,
    pub read: bool,
    pub last_error: String,
}
