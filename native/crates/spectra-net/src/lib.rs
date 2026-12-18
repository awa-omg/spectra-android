
pub mod address;
pub mod addressbook;
pub mod client;
pub mod download;
pub mod feed;
pub mod handshake;
pub mod proto;
pub mod sam;
mod server;
pub mod service;

use crate::address::{Address, Host};
use crate::client::Session;
use crate::handshake::{Me, handshake};
use crate::sam::{Sam, TunnelOptions};
use anyhow::{Context, Result, bail};
use download::Downloads;
use ed25519_dalek::SigningKey;
use sha2::{Digest, Sha256};
use spectra_core::store::Kind;
use spectra_core::{PeerRecord, Spectra, Trust, now_secs};
use std::collections::HashMap;
use std::sync::{Arc, Mutex, RwLock};
use std::time::Duration;
use tokio::io::{AsyncRead, AsyncWrite};

pub const I2P: &str = "i2p";

const I2P_CONNECT_TIMEOUT: Duration = Duration::from_secs(90);
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(60);

pub trait Conn: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> Conn for T {}
pub type BoxConn = Box<dyn Conn>;

pub struct NetConfig {

    pub sam_address: Option<String>,

    pub maintenance: bool,
}

impl Default for NetConfig {
    fn default() -> Self {
        Self {
            sam_address: None,
            maintenance: true,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum LinkState {

    Locked,

    Starting,
    Online,

    Offline(String),
}

pub struct Net {
    pub node: Arc<Spectra>,
    pub network: &'static str,

    sam_address: RwLock<String>,

    sam_address_pinned: bool,

    reconnect: tokio::sync::Notify,
    sam: RwLock<Option<Arc<Sam>>>,

    scout: RwLock<Option<Arc<Sam>>>,
    state: Mutex<LinkState>,
    pub downloads: Downloads,
    chunk_cache: Mutex<HashMap<String, Arc<Vec<[u8; 32]>>>>,

    discovery_lock: tokio::sync::Mutex<()>,
    scout_lock: tokio::sync::Mutex<()>,

    pool: Mutex<HashMap<String, Vec<feed::Pooled>>>,

    pub(crate) gossip_kick: tokio::sync::Notify,

    pub(crate) feed_kick: tokio::sync::Notify,

    gossip_lock: tokio::sync::Mutex<()>,
    discovery: Mutex<DiscoveryStatus>,
}

impl Net {
    pub async fn start(node: Arc<Spectra>, cfg: NetConfig) -> Arc<Net> {
        let settings = node.settings().unwrap_or_default();
        let sam_address_pinned = cfg.sam_address.is_some();
        let sam_address = cfg.sam_address.unwrap_or(settings.sam_address);
        let net = Arc::new(Net {
            node,
            network: I2P,
            sam_address: RwLock::new(sam_address),
            sam_address_pinned,
            reconnect: tokio::sync::Notify::new(),
            sam: RwLock::new(None),
            scout: RwLock::new(None),
            state: Mutex::new(LinkState::Starting),
            downloads: Downloads::default(),
            chunk_cache: Mutex::new(HashMap::new()),
            discovery_lock: tokio::sync::Mutex::new(()),
            scout_lock: tokio::sync::Mutex::new(()),
            pool: Mutex::new(HashMap::new()),
            gossip_kick: tokio::sync::Notify::new(),
            feed_kick: tokio::sync::Notify::new(),
            gossip_lock: tokio::sync::Mutex::new(()),
            discovery: Mutex::new(DiscoveryStatus::default()),
        });
        tokio::spawn(i2p_supervisor(net.clone()));
        if cfg.maintenance {
            tokio::spawn(maintenance(net.clone()));
            tokio::spawn(addressbook::discovery_loop(net.clone()));
            tokio::spawn(feed::feed_loop(net.clone()));
        }
        net
    }

    pub fn sam_address(&self) -> String {
        self.sam_address.read().unwrap().clone()
    }

    pub fn sam_address_pinned(&self) -> bool {
        self.sam_address_pinned
    }

    pub fn set_sam_address(&self, addr: &str) {
        if self.sam_address_pinned {
            return;
        }
        {
            let mut cur = self.sam_address.write().unwrap();
            if *cur == addr {
                return;
            }
            *cur = addr.to_string();
        }
        tracing::info!("I2P router address changed to {addr}; reconnecting");
        self.reconnect.notify_one();
    }

    pub fn restart_i2p_session(&self) {
        tracing::info!("I2P tunnel settings changed; reconnecting");
        self.reconnect.notify_one();
    }

    pub fn link_state(&self) -> LinkState {
        self.state.lock().unwrap().clone()
    }

    fn set_state(&self, s: LinkState) {
        *self.state.lock().unwrap() = s;
    }

    pub fn my_host(&self) -> Option<Host> {
        let sam = self.sam.read().unwrap();
        sam.as_ref()
            .filter(|s| s.is_alive())
            .map(|s| Host::I2p(s.b32.clone()))
    }

    pub fn is_reachable(&self) -> bool {
        self.my_host().is_some()
    }

    fn current_sam(&self) -> Result<Arc<Sam>> {
        match self.sam.read().unwrap().as_ref() {
            Some(s) if s.is_alive() => Ok(s.clone()),
            _ => match self.link_state() {
                LinkState::Locked => bail!("unlock Spectra to connect to I2P"),
                LinkState::Offline(why) => bail!("not connected to I2P: {why}"),
                _ => bail!("still connecting to I2P (building tunnels can take a minute or two)"),
            },
        }
    }

    async fn dial(&self, host: &Host) -> Result<BoxConn> {
        let sam = self.current_sam()?;
        let s = tokio::time::timeout(I2P_CONNECT_TIMEOUT, sam.connect(&host.to_string()))
            .await
            .context("the other node did not answer over I2P in time")??;
        Ok(Box::new(s))
    }

    pub(crate) async fn dial_scout(&self, target: &str) -> Result<BoxConn> {
        let scout = self.scout().await?;
        let s = tokio::time::timeout(I2P_CONNECT_TIMEOUT, scout.connect(target))
            .await
            .context("no answer over I2P in time")??;
        Ok(Box::new(s))
    }

    async fn scout(&self) -> Result<Arc<Sam>> {
        let current = || match self.scout.read().unwrap().as_ref() {
            Some(s) if s.is_alive() => Some(s.clone()),
            _ => None,
        };
        if let Some(s) = current() {
            return Ok(s);
        }
        let _g = self.scout_lock.lock().await;
        if let Some(s) = current() {
            return Ok(s);
        }
        self.current_sam()?;
        let s = open_scout(self)
            .await
            .context("couldn't open the discovery tunnels")?;
        *self.scout.write().unwrap() = Some(s.clone());
        Ok(s)
    }

    pub(crate) fn me<'a>(&self, key: &'a SigningKey) -> Result<Me<'a>> {
        let settings = self.node.settings()?;
        Ok(Me {
            key,
            network: self.network,
            address: self.my_host().map(|h| h.to_string()).unwrap_or_default(),
            announce_ok: settings.announce_me,
            age_recipient: self.node.age_recipient(self.network)?,
            name: settings.shared_name(),
            refuse: None,
        })
    }

    pub fn persona(&self) -> Result<SigningKey> {
        self.node.persona(self.network)
    }

    pub fn persona_hex(&self) -> Result<String> {
        Ok(hex::encode(self.persona()?.verifying_key().to_bytes()))
    }

    pub fn my_address(&self) -> Option<String> {
        Some(
            Address {
                host: self.my_host()?,
                persona: self.persona_hex().ok()?,
            }
            .to_string(),
        )
    }

    pub async fn connect(&self, peer: &PeerRecord) -> Result<Session> {
        let host = Host::parse(&peer.addr).context("peer has an invalid address")?;
        if self.node.is_blocked(&peer.persona)? || self.node.is_blocked(&host.to_string())? {
            bail!("you blocked this node");
        }
        let key = self.persona()?;
        let res: Result<Session> = async {
            let mut stream = self.dial(&host).await?;
            let me = self.me(&key)?;
            let vouched = host.to_string();
            let p = tokio::time::timeout(HANDSHAKE_TIMEOUT, handshake(&mut stream, &me, &vouched))
                .await
                .context("handshake timed out")??;
            if hex::encode(p.persona) != peer.persona {
                bail!("a different persona answered at that address");
            }
            Ok(Session { stream, peer: p })
        }
        .await;
        match &res {
            Ok(s) => {
                let _ = self.node.peer_seen(&peer.persona, Some(s.peer.announce_ok));
                let _ = self
                    .node
                    .set_peer_age_recipient(&peer.persona, &s.peer.age_recipient);
                let _ = self.node.set_peer_name(&peer.persona, &s.peer.name);
            }
            Err(e) => {
                let _ = self.node.peer_failed(&peer.persona, &format!("{e:#}"));
            }
        }
        res
    }

    pub async fn add_peer(
        &self,
        address: &str,
        nickname: &str,
        trust: Trust,
    ) -> Result<PeerRecord> {
        let a = Address::parse(address)?;
        if Some(a.persona.as_str()) == self.persona_hex().ok().as_deref() {
            bail!("that's your own address");
        }
        if self.node.is_blocked(&a.persona)? || self.node.is_blocked(&a.host.to_string())? {
            bail!("you blocked this node. Unblock it on the Peers page first");
        }
        let existing = self.node.peer(&a.persona)?;
        let rec = PeerRecord {
            persona: a.persona.clone(),
            network: self.network.into(),
            addr: a.host.to_string(),
            nickname: nickname.trim().into(),
            trust: existing
                .as_ref()
                .map(|p| {
                    if p.trust == Trust::Stranger {
                        trust
                    } else {
                        p.trust
                    }
                })
                .unwrap_or(trust),
            source: "manual".into(),
            announce_ok: existing.as_ref().map(|p| p.announce_ok).unwrap_or(false),
            first_seen: existing
                .as_ref()
                .map(|p| p.first_seen)
                .unwrap_or_else(now_secs),
            last_seen: existing.and_then(|p| p.last_seen),
            last_error: String::new(),
            age_recipient: String::new(),
            name: String::new(),
        };
        self.node.upsert_peer(&rec)?;

        self.node.set_peer_trust(&rec.persona, rec.trust)?;

        let _ = self.connect(&rec).await.map(|_| ());
        Ok(self.node.peer(&rec.persona)?.unwrap_or(rec))
    }

    pub async fn ping(&self, persona: &str) -> Result<()> {
        let peer = self.node.peer(persona)?.context("unknown peer")?;
        self.connect(&peer).await?.ping().await
    }

    pub async fn exchange(&self, persona: &str) -> Result<usize> {
        Ok(self.introductions_from(persona).await?.len())
    }

    pub async fn introductions_from(&self, persona: &str) -> Result<Vec<String>> {
        let announced = self
            .with_peer(persona, |s| Box::pin(s.peer_exchange()))
            .await?;
        let _ = self.node.peer_seen(persona, None);
        let me = self.persona_hex()?;
        let mut added = Vec::new();
        for a in announced.into_iter().take(50) {
            let Ok(host) = Host::parse(&a.addr) else {
                continue;
            };

            let key = a.persona.to_ascii_lowercase();
            if key == me || !spectra_core::is_valid_hash(&key) {
                continue;
            }
            let a = proto::PeerAnnouncement { persona: key, ..a };
            if self.node.is_blocked(&a.persona)? || self.node.is_blocked(&host.to_string())? {
                continue;
            }
            if self.node.peer(&a.persona)?.is_none() {
                self.node.upsert_peer(&PeerRecord {
                    persona: a.persona.clone(),
                    network: self.network.into(),
                    addr: host.to_string(),
                    nickname: String::new(),
                    trust: Trust::Stranger,
                    source: "exchange".into(),
                    announce_ok: true,
                    first_seen: now_secs(),
                    last_seen: None,
                    last_error: String::new(),
                    age_recipient: String::new(),
                    name: spectra_core::clean_name(&a.name),
                })?;
                let _ = self.node.set_peer_introducer(&a.persona, persona);
                added.push(a.persona);
            }
        }
        Ok(added)
    }

    pub fn kick_discovery(&self) {
        self.gossip_kick.notify_one();
    }

    fn gossip_candidates(&self) -> Result<Vec<PeerRecord>> {
        let now = now_secs();
        let week_ago = now - 7 * 86_400;
        let mut peers: Vec<PeerRecord> = self
            .node
            .peers()?
            .into_iter()
            .filter(|p| p.network == self.network)
            .filter(|p| {
                if p.trust != Trust::Stranger {
                    return true;
                }
                match p.last_seen {
                    Some(t) => t >= week_ago,
                    None => p.first_seen >= now - 86_400 || p.last_error.is_empty(),
                }
            })
            .collect();

        peers.sort_by_key(|p| {
            (
                p.trust == Trust::Stranger,
                std::cmp::Reverse(p.last_seen.unwrap_or(0)),
            )
        });
        Ok(peers)
    }

    pub fn discovery_status(&self) -> DiscoveryStatus {
        self.discovery.lock().unwrap().clone()
    }

    fn set_discovery(&self, f: impl FnOnce(&mut DiscoveryStatus)) {
        f(&mut self.discovery.lock().unwrap());
    }

    pub fn force_discovery(self: &Arc<Self>) -> bool {
        if self.discovery_status().running {
            return false;
        }
        self.set_discovery(|d| {
            d.running = true;
            d.forced = true;
            d.phase = "Starting".into();
        });
        let net = self.clone();
        tokio::spawn(async move {
            let _g = net.gossip_lock.lock().await;
            if !net.node.address_books().unwrap_or_default().is_empty() {
                net.set_discovery(|d| d.phase = "Reading address books".into());
                match net.refresh_address_books_with(true).await {
                    Ok(n) => net.set_discovery(|d| d.reseed = format!("Address books: {n} new")),
                    Err(e) => net.set_discovery(|d| d.reseed = format!("Address books: {e:#}")),
                }
            }
            if let Err(e) = net.gossip_round_locked().await {
                tracing::warn!("introductions: {e:#}");
            }
            net.set_discovery(|d| d.forced = false);
        });
        true
    }

    pub async fn gossip_round(self: &Arc<Self>) -> Result<(usize, usize)> {
        let _g = self.gossip_lock.lock().await;
        self.gossip_round_locked().await
    }

    async fn gossip_round_locked(self: &Arc<Self>) -> Result<(usize, usize)> {
        let mut wave: Vec<String> = self
            .gossip_candidates()?
            .into_iter()
            .map(|p| p.persona)
            .collect();
        self.set_discovery(|d| {
            d.running = true;
            d.started_at = now_secs();
            d.asked = 0;
            d.answered = 0;
            d.new = 0;
            d.failed.clear();
            d.phase = format!("Asking {} nodes whom they know", wave.len());
        });
        let mut asked: std::collections::HashSet<String> = Default::default();
        let (mut reached, mut new) = (0, 0);
        let mut failed: HashMap<String, String> = HashMap::new();
        let sem = Arc::new(tokio::sync::Semaphore::new(GOSSIP_PARALLEL));
        for pass in 0..=GOSSIP_RETRIES {
            while !wave.is_empty() && asked.len() < GOSSIP_BUDGET {
                let mut set = tokio::task::JoinSet::new();
                for p in wave.drain(..) {
                    if asked.len() >= GOSSIP_BUDGET || !asked.insert(p.clone()) {
                        continue;
                    }
                    self.set_discovery(|d| d.asked = asked.len());
                    let (net, sem) = (self.clone(), sem.clone());
                    set.spawn(async move {
                        let _permit = sem.acquire().await;
                        let r = net.introductions_from(&p).await;
                        (p, r)
                    });
                }
                while let Some(r) = set.join_next().await {
                    let Ok((p, r)) = r else { continue };
                    match r {
                        Ok(found) => {
                            failed.remove(&p);
                            reached += 1;
                            new += found.len();
                            self.set_discovery(|d| {
                                d.answered = reached;
                                d.new = new;
                            });
                            wave.extend(found);
                        }
                        Err(e) => {
                            failed.insert(p, format!("{e:#}"));
                        }
                    }
                }
            }
            if failed.is_empty() || pass == GOSSIP_RETRIES {
                break;
            }

            let delay = GOSSIP_RETRY_DELAY * (pass as u32 + 1);
            self.set_discovery(|d| {
                d.phase = format!(
                    "{} didn't answer; trying them again in {}s",
                    failed.len(),
                    delay.as_secs()
                );
            });
            tokio::time::sleep(delay).await;
            for p in failed.keys() {
                asked.remove(p);
            }
            wave = failed.keys().cloned().collect();
        }
        if new > 0 {
            tracing::info!("introductions: met {new} new nodes through {reached} others");
            self.feed_kick.notify_one();
        }
        if !failed.is_empty() {
            tracing::info!("introductions: {} nodes didn't answer", failed.len());
        }
        self.set_discovery(|d| {
            d.running = false;
            d.finished_at = now_secs();
            d.asked = asked.len();
            d.answered = reached;
            d.new = new;
            d.failed = failed.into_iter().collect();
            d.phase.clear();
        });
        Ok((reached, new))
    }

    pub async fn deliver_queued(&self) {
        let Ok(queued) = self.node.queued_messages() else {
            return;
        };
        let mut by_peer: HashMap<String, Vec<spectra_core::MessageRecord>> = HashMap::new();
        for m in queued {
            by_peer.entry(m.peer.clone()).or_default().push(m);
        }
        for (persona, msgs) in by_peer {
            let Ok(Some(peer)) = self.node.peer(&persona) else {
                continue;
            };
            let mut session = match self.connect(&peer).await {
                Ok(s) => s,
                Err(e) => {
                    for m in &msgs {
                        let _ = self.node.set_message_state(
                            m.id,
                            spectra_core::MessageState::Queued,
                            &format!("{e:#}"),
                        );
                    }
                    continue;
                }
            };
            for m in msgs {
                let r = session.send_message(&m.ciphertext, &m.signature).await;
                let (state, err) = match r {
                    Ok(()) => (spectra_core::MessageState::Sent, String::new()),
                    Err(e) => (spectra_core::MessageState::Queued, format!("{e:#}")),
                };
                let _ = self.node.set_message_state(m.id, state, &err);
            }
        }
    }

    pub(crate) async fn chunk_hashes(&self, hash: &str) -> Result<Arc<Vec<[u8; 32]>>> {
        if let Some(c) = self.chunk_cache.lock().unwrap().get(hash) {
            return Ok(c.clone());
        }
        let node = self.node.clone();
        let h = hash.to_string();
        let chunks = tokio::task::spawn_blocking(move || -> Result<Vec<[u8; 32]>> {
            let bytes = node.store().get(Kind::Blob, &h)?.context("missing blob")?;
            Ok(bytes
                .chunks(proto::CHUNK_SIZE as usize)
                .map(|c| Sha256::digest(c).into())
                .collect())
        })
        .await??;
        let chunks = Arc::new(chunks);
        let mut cache = self.chunk_cache.lock().unwrap();
        if cache.len() > 256 {
            cache.clear();
        }
        cache.insert(hash.to_string(), chunks.clone());
        Ok(chunks)
    }
}

pub(crate) const GOSSIP_RETRY_DELAY: Duration = Duration::from_secs(20);

const GOSSIP_BUDGET: usize = 300;
const GOSSIP_PARALLEL: usize = 6;

const GOSSIP_RETRIES: usize = 2;
const GOSSIP_EVERY: Duration = Duration::from_secs(300);

const GOSSIP_SOON: Duration = Duration::from_secs(60);

#[derive(Clone, Debug, Default)]
pub struct DiscoveryStatus {
    pub running: bool,

    pub forced: bool,

    pub phase: String,
    pub started_at: i64,
    pub finished_at: i64,

    pub asked: usize,
    pub answered: usize,

    pub new: usize,

    pub failed: Vec<(String, String)>,

    pub next_at: i64,

    pub reseed: String,
}

async fn maintenance(net: Arc<Net>) {
    tokio::time::sleep(Duration::from_secs(10)).await;
    let mut soon = GOSSIP_SOON;
    loop {
        if net.node.is_locked() || !net.is_reachable() {
            tokio::time::sleep(Duration::from_secs(5)).await;
            continue;
        }
        if let Err(e) = net.gossip_round().await {
            tracing::warn!("introductions: {e:#}");
        }
        net.deliver_queued().await;
        let wait = if net.discovery_status().failed.is_empty() {
            soon = GOSSIP_SOON;
            GOSSIP_EVERY
        } else {
            let w = soon;
            soon = (soon * 2).min(GOSSIP_EVERY);
            w
        };
        net.set_discovery(|d| d.next_at = now_secs() + wait.as_secs() as i64);
        tokio::select! {
            _ = tokio::time::sleep(wait) => {}
            _ = net.gossip_kick.notified() => {}
        }
    }
}

async fn i2p_supervisor(net: Arc<Net>) {
    let mut backoff = Duration::from_secs(5);
    let mut settle: Option<tokio::time::Instant> = None;
    loop {
        if net.node.is_locked() {
            net.set_state(LinkState::Locked);
            tokio::time::sleep(Duration::from_secs(2)).await;
            continue;
        }
        net.set_state(LinkState::Starting);
        match open_session(&net).await {
            Ok(sam) => {
                backoff = Duration::from_secs(5);
                settle = None;
                tracing::info!("on I2P as {}.b32.i2p", sam.b32);
                *net.sam.write().unwrap() = Some(sam.clone());
                net.set_state(LinkState::Online);
                for _ in 0..sam.parallel_accepts() {
                    tokio::spawn(server::accept_loop(net.clone(), sam.clone()));
                }
                match open_scout(&net).await {
                    Ok(s) => *net.scout.write().unwrap() = Some(s),
                    Err(e) => tracing::warn!("I2P discovery session: {e:#}"),
                }
                let switched = tokio::select! {
                    _ = sam.closed() => false,
                    _ = net.reconnect.notified() => true,
                };
                *net.sam.write().unwrap() = None;
                let scout = net.scout.write().unwrap().take();
                if switched {
                    sam.close();
                    if let Some(s) = scout {
                        s.close();
                    }
                    backoff = Duration::from_secs(5);
                    settle = Some(tokio::time::Instant::now() + Duration::from_secs(180));
                    continue;
                }
                tracing::warn!("the I2P router ended the session; reconnecting");
                net.set_state(LinkState::Offline(
                    "the I2P router stopped or restarted; reconnecting".into(),
                ));
            }
            Err(e) => {
                tracing::warn!("I2P: {e:#}");
                if !settle.is_some_and(|t| tokio::time::Instant::now() < t) {
                    net.set_state(LinkState::Offline(format!("{e:#}")));
                }
            }
        }

        let settling = settle.is_some_and(|t| tokio::time::Instant::now() < t);
        let switched = tokio::select! {
            _ = tokio::time::sleep(if settling { Duration::from_secs(3) } else { backoff }) => false,
            _ = net.reconnect.notified() => true,
        };
        backoff = if switched {
            Duration::from_secs(5)
        } else if settling {
            backoff
        } else {
            (backoff * 2).min(Duration::from_secs(120))
        };
    }
}

async fn open_session(net: &Net) -> Result<Arc<Sam>> {
    let (public, private) = match net.node.i2p_destination(net.network)? {
        Some(d) => d,
        None => {
            let (p, k) = sam::generate_destination(&net.sam_address()).await?;
            net.node.set_i2p_destination(net.network, &p, &k)?;
            (p, k)
        }
    };
    let hops = net.node.settings()?.tunnel_hops;
    Sam::create(
        &net.sam_address(),
        &public,
        &private,
        &TunnelOptions {
            hops,
            quantity: TunnelOptions::default().quantity,
        },
    )
    .await
}

async fn open_scout(net: &Net) -> Result<Arc<Sam>> {
    let (public, private) = sam::generate_destination(&net.sam_address()).await?;
    let hops = net.node.settings()?.tunnel_hops;
    Sam::create(
        &net.sam_address(),
        &public,
        &private,
        &TunnelOptions { hops, quantity: 2 },
    )
    .await
}
