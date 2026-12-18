
use crate::address::{Address, Host};
use crate::service::{
    MAX_NSFW_LIST, NSFW_PATH, WHOAMI_PATH, WhoAmI, parse_nsfw_list, parse_whoami,
};
use crate::{BoxConn, Net, sam};
use anyhow::{Context, Result, bail};
use spectra_core::discovery::Probe;
use spectra_core::{PeerRecord, Trust, now_secs};
use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

pub const MAX_FEED_BYTES: usize = 16 * 1024 * 1024;
pub const REFRESH_EVERY: Duration = Duration::from_secs(6 * 3600);

pub const RESEED_BELOW: usize = 5;
const HTTP_TIMEOUT: Duration = Duration::from_secs(120);

const PROBES_PER_RUN: usize = 40;
const PARALLEL_PROBES: usize = 4;

const RETRY_FAILED_AFTER: i64 = 3600;

const PROBE_RETRIES: usize = 2;

const NSFW_REFRESH: i64 = 6 * 3600;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FeedUrl {
    pub host: String,
    pub path: String,
}

impl FeedUrl {
    pub fn parse(url: &str) -> Result<FeedUrl> {
        let rest = url
            .trim()
            .strip_prefix("http://")
            .context("address book URLs start with http:// (I2P encrypts the stream itself)")?;
        let (host, path) = match rest.find('/') {
            Some(i) => (&rest[..i], &rest[i..]),
            None => (rest, "/"),
        };
        let host = host.to_ascii_lowercase();
        let ok = Host::parse(&host).is_ok() || sam::is_valid_i2p_name(&host);
        if !ok {
            bail!("address books are only read over I2P, like http://reg.i2p/hosts.txt");
        }
        if path.chars().any(|c| c.is_whitespace() || c.is_control()) {
            bail!("the URL path has spaces or control characters");
        }
        Ok(FeedUrl {
            host,
            path: path.split('#').next().unwrap_or("/").to_string(),
        })
    }
}

impl std::fmt::Display for FeedUrl {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "http://{}{}", self.host, self.path)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HostEntry {
    pub name: String,

    pub destination: String,
    pub props: HashMap<String, String>,
}

impl HostEntry {

    pub fn is_spectra_candidate(&self) -> bool {
        let base = self.name.strip_suffix(".i2p").unwrap_or(&self.name);
        base.split('.')
            .any(|l| l == "spectra" || l.starts_with("spectra-"))
            || self.props.contains_key("spectra")
    }
}

pub fn parse_hosts(text: &str) -> Vec<HostEntry> {
    let mut out = Vec::new();
    for line in text.lines() {
        let line = line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let (main, props) = match line.split_once("#!") {
            Some((m, p)) => (m, p),
            None => (line, ""),
        };
        let Some((name, dest)) = main.split_once('=') else {
            continue;
        };
        let name = name.trim().to_ascii_lowercase();
        let dest = dest.trim();
        if !sam::is_valid_i2p_name(&name) || dest.len() < 516 {
            continue;
        }
        if props.contains("action=remove") {
            continue;
        }
        if sam::b32_of(dest).is_err() {
            continue;
        }
        let props = props
            .split('#')
            .filter_map(|kv| kv.split_once('='))
            .map(|(k, v)| (k.to_string(), v.to_string()))
            .collect();
        out.push(HostEntry {
            name,
            destination: dest.to_string(),
            props,
        });
    }
    out
}

async fn http_get<S: AsyncRead + AsyncWrite + Unpin>(
    s: &mut S,
    host: &str,
    path: &str,
    max: usize,
) -> Result<String> {
    tokio::time::timeout(HTTP_TIMEOUT, async {
        s.write_all(
            format!(
                "GET {path} HTTP/1.1\r\nHost: {host}\r\nUser-Agent: Spectra\r\n\
                 Accept: text/plain\r\nConnection: close\r\n\r\n"
            )
            .as_bytes(),
        )
        .await?;

        let mut buf = Vec::new();
        let limit = max + 64 * 1024;
        let mut tmp = [0u8; 16 * 1024];

        let mut head_end: Option<(usize, Option<usize>)> = None;
        loop {
            let n = s.read(&mut tmp).await?;
            if n == 0 {
                break;
            }
            let scan_from = buf.len().saturating_sub(3);
            buf.extend_from_slice(&tmp[..n]);
            if buf.len() > limit {
                bail!("the answer is larger than {max} bytes");
            }
            if head_end.is_none() {
                if let Some(i) = buf[scan_from..].windows(4).position(|w| w == b"\r\n\r\n") {
                    let split = scan_from + i;
                    let head = String::from_utf8_lossy(&buf[..split]).to_ascii_lowercase();
                    let len = head.lines().find_map(|l| {
                        l.strip_prefix("content-length:")
                            .and_then(|v| v.trim().parse::<usize>().ok())
                    });
                    head_end = Some((split, len));
                } else if buf.len() > 64 * 1024 {
                    bail!("malformed HTTP answer");
                }
            }
            if let Some((split, Some(len))) = head_end
                && buf.len() >= split.saturating_add(4).saturating_add(len)
            {
                break;
            }
        }
        if buf.is_empty() {
            bail!("the connection closed without an answer");
        }
        let split = buf
            .windows(4)
            .position(|w| w == b"\r\n\r\n")
            .context("malformed HTTP answer")?;
        let head = std::str::from_utf8(&buf[..split]).context("malformed HTTP headers")?;
        let mut lines = head.split("\r\n");
        let status: u16 = lines
            .next()
            .and_then(|l| l.split_whitespace().nth(1))
            .and_then(|c| c.parse().ok())
            .context("malformed HTTP status line")?;
        let (mut length, mut chunked) = (None, false);
        for l in lines {
            if let Some((k, v)) = l.split_once(':') {
                let (k, v) = (k.trim().to_ascii_lowercase(), v.trim().to_ascii_lowercase());
                if k == "content-length" {
                    length = v.parse::<usize>().ok();
                } else if k == "transfer-encoding" && v.contains("chunked") {
                    chunked = true;
                } else if k == "content-encoding" && v != "identity" {
                    bail!("the server sent compressed data");
                }
            }
        }
        let mut body = buf[split + 4..].to_vec();
        if chunked {
            body = dechunk(&body)?;
        } else if let Some(n) = length {
            if body.len() < n {
                bail!("the answer was cut off");
            }
            body.truncate(n);
        }
        if status != 200 {
            bail!("the server answered HTTP {status}");
        }
        if body.len() > max {
            bail!("the answer is larger than {max} bytes");
        }
        String::from_utf8(body).context("the answer isn't text")
    })
    .await
    .context("no answer in time")?
}

fn dechunk(mut b: &[u8]) -> Result<Vec<u8>> {
    let mut out = Vec::new();
    loop {
        let nl = b
            .windows(2)
            .position(|w| w == b"\r\n")
            .context("malformed chunked answer")?;
        let size_str = std::str::from_utf8(&b[..nl])?;
        let size = usize::from_str_radix(size_str.split(';').next().unwrap_or("").trim(), 16)
            .context("malformed chunk size")?;
        b = &b[nl + 2..];
        if size == 0 {
            return Ok(out);
        }
        if b.len() < size.saturating_add(2) {
            bail!("the answer was cut off");
        }
        out.extend_from_slice(&b[..size]);
        b = &b[size + 2..];
    }
}

impl Net {

    async fn resolve(&self, host: &str) -> Result<String> {
        if Host::parse(host).is_ok() || (host.len() >= 516 && sam::b32_of(host).is_ok()) {
            return Ok(host.to_string());
        }
        sam::lookup(&self.sam_address(), host)
            .await
            .with_context(|| {
                format!(
                    "your I2P router doesn't know {host} (its address book may still be filling)"
                )
            })
    }

    async fn fetch_over_scout(&self, host: &str, path: &str, max: usize) -> Result<String> {
        let target = self.resolve(host).await?;
        let mut s: BoxConn = self.dial_scout(&target).await?;
        http_get(&mut s, host, path, max).await
    }

    async fn refuse_own(&self, host: &str) -> Result<()> {
        let Some(Host::I2p(mine)) = self.my_host() else {
            return Ok(());
        };
        let theirs = match Host::parse(host) {
            Ok(Host::I2p(b)) => Some(b),
            Err(_) if sam::is_valid_i2p_name(host) => sam::lookup(&self.sam_address(), host)
                .await
                .ok()
                .and_then(|d| sam::b32_of(&d).ok()),
            Err(_) => None,
        };
        if theirs.as_deref() == Some(mine.as_str()) {
            bail!(
                "that's this node's own address. Give it to other people so they can add you; you don't need to add yourself"
            );
        }
        Ok(())
    }

    pub async fn block_input(&self, input: &str, label: &str) -> Result<String> {
        let input = input.trim();
        if let Ok(a) = Address::parse(input) {
            let label = if label.trim().is_empty() {
                spectra_core::word_name(&a.persona)
            } else {
                label.to_string()
            };
            self.node.block_peer(&a.persona, &label)?;
            self.node.block_address(&a.host.to_string(), &label)?;
            self.forget_sessions(&a.persona);
            return Ok(label);
        }
        let lower = input
            .trim_start_matches("spectra://")
            .trim_start_matches("http://")
            .trim_end_matches('/')
            .to_ascii_lowercase();
        if lower.len() == 64 && hex::decode(&lower).is_ok() {
            self.node.block_peer(&lower, label)?;
            self.forget_sessions(&lower);
            return Ok(self
                .node
                .blocked()?
                .into_iter()
                .find(|b| b.key == lower)
                .map(|b| b.label)
                .unwrap_or(lower));
        }
        let addr = match Host::parse(&lower) {
            Ok(h) => h.to_string(),
            Err(_) if sam::is_valid_i2p_name(&lower) => {
                let dest = self.resolve(&lower).await?;
                format!("{}.b32.i2p", sam::b32_of(&dest)?)
            }
            Err(_) => bail!("that isn't a Spectra address, node key, .b32.i2p address or I2P name"),
        };
        let label = if label.trim().is_empty() && !lower.ends_with(".b32.i2p") {
            lower.clone()
        } else {
            label.to_string()
        };

        for p in self.node.peers()?.into_iter().filter(|p| p.addr == addr) {
            self.node.block_peer(&p.persona, &label)?;
            self.forget_sessions(&p.persona);
        }
        self.node.block_address(&addr, &label)?;
        Ok(if label.is_empty() { addr } else { label })
    }

    pub async fn probe(&self, target: &str) -> Result<WhoAmI> {
        let dest = self.resolve(target).await?;
        let address = match Host::parse(&dest) {
            Ok(h) => h.to_string(),
            Err(_) => format!("{}.b32.i2p", sam::b32_of(&dest)?),
        };
        if self.node.is_blocked(&address)? {
            bail!("you blocked this node. Unblock it on the Peers page first");
        }
        let mut s = self.dial_scout(&dest).await?;
        let text = http_get(&mut s, &address, WHOAMI_PATH, 16 * 1024)
            .await
            .context("it didn't answer like a Spectra node")?;
        let w = parse_whoami(&text, self.network, &address)?;
        if Some(w.persona.as_str()) == self.persona_hex().ok().as_deref() {
            bail!("that's this node");
        }
        Ok(w)
    }

    pub async fn add_peer_any(
        &self,
        input: &str,
        nickname: &str,
        trust: Trust,
    ) -> Result<PeerRecord> {
        let input = input.trim();
        if Address::parse(input).is_ok() {
            return self.add_peer(input, nickname, trust).await;
        }
        let host = input
            .trim_start_matches("spectra://")
            .trim_start_matches("http://")
            .trim_end_matches('/')
            .to_ascii_lowercase();
        self.refuse_own(&host).await?;
        let w = self.probe(&host).await?;
        let nick = if nickname.trim().is_empty() && !host.ends_with(".b32.i2p") {
            host.clone()
        } else {
            nickname.to_string()
        };
        self.add_peer(&format!("{}/{}", w.address, w.persona), &nick, trust)
            .await
    }

    pub async fn refresh_address_books(&self) -> Result<usize> {
        self.refresh_address_books_with(false).await
    }

    pub async fn refresh_address_books_with(&self, retry_failed: bool) -> Result<usize> {
        let _g = self.discovery_lock.lock().await;
        let mut candidates: Vec<HostEntry> = Vec::new();
        for book in self.node.address_books()? {
            let res: Result<Vec<HostEntry>> = async {
                let url = FeedUrl::parse(&book.url)?;
                let text = self
                    .fetch_over_scout(&url.host, &url.path, MAX_FEED_BYTES)
                    .await?;
                Ok(parse_hosts(&text))
            }
            .await;
            match res {
                Ok(entries) => {
                    let found: Vec<HostEntry> = entries
                        .iter()
                        .filter(|e| e.is_spectra_candidate())
                        .cloned()
                        .collect();
                    self.node.address_book_fetched(
                        &book.url,
                        Ok((entries.len() as u32, found.len() as u32)),
                    )?;
                    candidates.extend(found);
                }
                Err(e) => {
                    self.node
                        .address_book_fetched(&book.url, Err(&format!("{e:#}")))?;
                }
            }
        }

        let known: std::collections::HashSet<String> =
            self.node.peers()?.into_iter().map(|p| p.addr).collect();
        let now = now_secs();
        let mut todo = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for e in candidates {
            let Ok(b32) = sam::b32_of(&e.destination) else {
                continue;
            };
            let addr = format!("{b32}.b32.i2p");
            if known.contains(&addr) || !seen.insert(b32.clone()) {
                continue;
            }
            if self.node.is_blocked(&addr)? {
                continue;
            }
            match self.node.probe(&b32)? {
                Some(p) if !p.persona.is_empty() => continue,
                Some(p) if !retry_failed && now - p.probed_at < RETRY_FAILED_AFTER => continue,
                _ => todo.push((b32, e)),
            }
            if todo.len() >= PROBES_PER_RUN {
                break;
            }
        }
        let mut added = 0;
        for pass in 0..=PROBE_RETRIES {
            let mut failed = Vec::new();
            for batch in todo.chunks(PARALLEL_PROBES) {
                let results =
                    futures_join(batch.iter().map(|(_, e)| self.probe(&e.destination))).await;
                for ((b32, e), r) in batch.iter().zip(results) {
                    let mut probe = Probe {
                        b32: b32.clone(),
                        name: e.name.clone(),
                        probed_at: now_secs(),
                        persona: String::new(),
                        error: String::new(),
                    };
                    match r {
                        Ok(w) => {
                            probe.persona = w.persona.clone();
                            if self.node.is_blocked(&w.persona)? {
                                self.node.record_probe(&probe)?;
                                continue;
                            }
                            if self.node.peer(&w.persona)?.is_none() {
                                self.node.upsert_peer(&PeerRecord {
                                    persona: w.persona,
                                    network: self.network.into(),
                                    addr: w.address,
                                    nickname: e.name.clone(),
                                    trust: Trust::Stranger,
                                    source: "addressbook".into(),
                                    announce_ok: true,
                                    first_seen: now_secs(),
                                    last_seen: Some(now_secs()),
                                    last_error: String::new(),
                                    age_recipient: String::new(),
                                    name: w.display_name,
                                })?;
                                added += 1;
                            }
                        }
                        Err(err) => {
                            probe.error = format!("{err:#}");
                            failed.push((b32.clone(), e.clone()));
                        }
                    }
                    self.node.record_probe(&probe)?;
                }
            }
            if failed.is_empty() || pass == PROBE_RETRIES {
                if !failed.is_empty() {
                    tracing::info!("address books: {} names didn't answer", failed.len());
                }
                break;
            }
            tokio::time::sleep(crate::GOSSIP_RETRY_DELAY * (pass as u32 + 1)).await;
            todo = failed;
        }
        if added > 0 {

            self.kick_discovery();
        }
        Ok(added)
    }

    pub fn live_peer_count(&self) -> usize {
        let since = now_secs() - 3 * 86_400;
        self.node
            .peers()
            .map(|v| {
                v.iter()
                    .filter(|p| {
                        p.network == self.network && p.last_seen.is_some_and(|t| t >= since)
                    })
                    .count()
            })
            .unwrap_or(0)
    }

    pub fn needs_reseed(&self) -> bool {
        let books = self.node.address_books().unwrap_or_default();
        if books.is_empty() {
            return false;
        }
        books.iter().all(|b| b.last_ok.is_none()) || self.live_peer_count() < RESEED_BELOW
    }

    pub async fn fetch_nsfw_list(&self, persona: &str) -> Result<Vec<String>> {
        let peer = self.node.peer(persona)?.context("unknown peer")?;
        let host = Host::parse(&peer.addr)?.to_string();
        let mut s = self.dial_scout(&host).await?;
        let text = http_get(&mut s, &host, NSFW_PATH, MAX_NSFW_LIST)
            .await
            .context("they don't share an NSFW list (or are offline)")?;
        parse_nsfw_list(&text, persona)
    }

    pub async fn refresh_nsfw_list(&self, persona: &str) -> Result<usize> {
        match self.fetch_nsfw_list(persona).await {
            Ok(h) => {
                self.node.nsfw_subscription_fetched(persona, Ok(&h))?;
                Ok(h.len())
            }
            Err(e) => {
                self.node
                    .nsfw_subscription_fetched(persona, Err(&format!("{e:#}")))?;
                Err(e)
            }
        }
    }

    pub async fn refresh_nsfw_lists(&self) {
        let Ok(subs) = self.node.nsfw_subscriptions() else {
            return;
        };
        let now = now_secs();
        for s in subs {
            if s.fetched_at.is_some_and(|t| now - t < NSFW_REFRESH) {
                continue;
            }
            let _ = self.refresh_nsfw_list(&s.persona).await;
        }
    }
}

async fn futures_join<F, T>(futs: impl Iterator<Item = F>) -> Vec<T>
where
    F: std::future::Future<Output = T>,
{
    let mut pinned: Vec<std::pin::Pin<Box<F>>> = futs.map(Box::pin).collect();
    let mut out: Vec<Option<T>> = (0..pinned.len()).map(|_| None).collect();
    std::future::poll_fn(|cx| {
        let mut pending = false;
        for (i, f) in pinned.iter_mut().enumerate() {
            if out[i].is_none() {
                match f.as_mut().poll(cx) {
                    std::task::Poll::Ready(v) => out[i] = Some(v),
                    std::task::Poll::Pending => pending = true,
                }
            }
        }
        if pending {
            std::task::Poll::Pending
        } else {
            std::task::Poll::Ready(())
        }
    })
    .await;
    out.into_iter().map(|v| v.unwrap()).collect()
}

pub(crate) async fn discovery_loop(net: Arc<Net>) {
    tokio::time::sleep(Duration::from_secs(20)).await;
    loop {
        if net.node.is_locked() || !net.is_reachable() {
            tokio::time::sleep(Duration::from_secs(30)).await;
            continue;
        }
        if net
            .node
            .settings()
            .map(|s| s.discover_auto)
            .unwrap_or(false)
            && net.needs_reseed()
        {
            match net.refresh_address_books().await {
                Ok(n) if n > 0 => tracing::info!("address books: found {n} new Spectra nodes"),
                Ok(_) => {}
                Err(e) => tracing::warn!("address books: {e:#}"),
            }
        }
        net.refresh_nsfw_lists().await;
        tokio::time::sleep(REFRESH_EVERY).await;
    }
}
