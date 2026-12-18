use anyhow::{Context, Result, anyhow, bail};
use serde_json::{Value, json};
use spectra_core::identity::{Protection, fingerprint};
use spectra_core::rank::{Reason, Sort, Taste};
use spectra_core::store::Kind;
use spectra_core::{
    Board, FeedItem, FeedViewQuery, ImageRecord, ImportOutcome, NsfwMode, PeerRecord, Settings,
    Share, Spectra, TimestampPrecision, Trust, clean_name, is_valid_hash, now_secs,
    parse_host_port, word_name,
};
use spectra_net::download::{DlState, SaveRequest};
use spectra_net::{LinkState, Net, NetConfig};
use std::collections::{HashMap, HashSet, VecDeque};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::Path;
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};
use std::time::{Duration, Instant};
use tokio::runtime::Runtime;

const PAGE: usize = 60;

struct Bridge {
    runtime: Runtime,
    node: Arc<Spectra>,
    net: Arc<Net>,
    feed_memory: Mutex<FeedMemory>,
}

static BRIDGE: OnceLock<Bridge> = OnceLock::new();
static START_ERROR: Mutex<Option<String>> = Mutex::new(None);
static START_LOCK: Mutex<()> = Mutex::new(());

#[derive(Default)]
struct FeedMemory {
    last_first: [Vec<String>; 2],
    seeds: VecDeque<(u64, HashSet<String>)>,
}

impl FeedMemory {
    const KEEP: usize = 32;

    fn demote_for(&mut self, seed: Option<u64>, following: bool) -> (u64, HashSet<String>) {
        if let Some(s) = seed {
            let demote = self
                .seeds
                .iter()
                .find(|(k, _)| *k == s)
                .map(|(_, d)| d.clone())
                .unwrap_or_default();
            return (s, demote);
        }
        let mut raw = [0u8; 8];
        let _ = getrandom::fill(&mut raw);
        let s = u64::from_le_bytes(raw) >> 16;
        let demote: HashSet<String> = self.last_first[following as usize]
            .iter()
            .cloned()
            .collect();
        self.seeds.push_back((s, demote.clone()));
        while self.seeds.len() > Self::KEEP {
            self.seeds.pop_front();
        }
        (s, demote)
    }
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn envelope(result: Result<Value>) -> String {
    match result {
        Ok(data) => json!({ "ok": true, "data": data }).to_string(),
        Err(e) => json!({ "ok": false, "error": format!("{e:#}") }).to_string(),
    }
}

fn guarded<T>(f: impl FnOnce() -> Result<T>) -> Result<T> {
    catch_unwind(AssertUnwindSafe(f))
        .unwrap_or_else(|_| Err(anyhow!("Spectra hit an internal error")))
}

fn bridge() -> Result<&'static Bridge> {
    BRIDGE
        .get()
        .ok_or_else(|| anyhow!("Spectra hasn't started yet"))
}

fn str_arg(a: &Value, key: &str) -> String {
    a.get(key).and_then(Value::as_str).unwrap_or("").to_string()
}

fn flag(a: &Value, key: &str) -> bool {
    a.get(key).and_then(Value::as_bool).unwrap_or(false)
}

fn check_persona(p: &str) -> Result<()> {
    if is_valid_hash(p) {
        Ok(())
    } else {
        bail!("That person isn't known here")
    }
}

fn check_hash(h: &str) -> Result<()> {
    if is_valid_hash(h) {
        Ok(())
    } else {
        bail!("That image isn't valid")
    }
}

fn split_tags(s: &str) -> Vec<String> {
    s.split(',')
        .map(str::trim)
        .filter(|t| !t.is_empty())
        .map(String::from)
        .collect()
}

fn fingerprint_hex(persona: &str) -> String {
    hex::decode(persona)
        .ok()
        .and_then(|b| <[u8; 32]>::try_from(b).ok())
        .map(|k| fingerprint(&k))
        .unwrap_or_default()
}

pub fn start(data_dir: &str, sam: Option<String>) -> String {
    let _guard = lock(&START_LOCK);
    if BRIDGE.get().is_some() {
        return envelope(Ok(json!({})));
    }
    let result = guarded(|| {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(3)
            .thread_name("spectra")
            .enable_all()
            .build()
            .context("starting the background threads")?;
        let node = Arc::new(Spectra::open(Path::new(data_dir))?);
        let net = runtime.block_on(Net::start(
            node.clone(),
            NetConfig {
                sam_address: sam,
                maintenance: true,
            },
        ));
        BRIDGE
            .set(Bridge {
                runtime,
                node,
                net,
                feed_memory: Mutex::new(FeedMemory::default()),
            })
            .map_err(|_| anyhow!("Spectra is already running"))
    });
    match &result {
        Ok(()) => *lock(&START_ERROR) = None,
        Err(e) => *lock(&START_ERROR) = Some(format!("{e:#}")),
    }
    envelope(result.map(|()| json!({})))
}

pub fn invoke(op: &str, args: &str) -> String {
    let parsed = if args.trim().is_empty() {
        Ok(json!({}))
    } else {
        serde_json::from_str::<Value>(args).context("the request isn't valid JSON")
    };
    match parsed {
        Ok(a) => envelope(guarded(|| dispatch(op, &a))),
        Err(e) => envelope(Err(e)),
    }
}

fn dispatch(op: &str, a: &Value) -> Result<Value> {
    if op == "status" {
        return status();
    }
    let b = bridge()?;
    if op != "unlock" && b.node.is_locked() {
        bail!("Spectra is locked");
    }
    match op {
        "unlock" => unlock(b, a),
        "lock" => {
            b.node.lock();
            Ok(json!({}))
        }
        "setup" => setup(b, a),
        "protect" => protect(b, a),
        "change_passphrase" => change_passphrase(b, a),
        "settings" => settings_json(b),
        "settings_save" => settings_save(b, a),
        "feed" => feed(b, a),
        "feed_refresh" => feed_refresh(b),
        "pin" => pin(b, a),
        "save_pin" => save_pin(b, a),
        "library" => library(b, a),
        "image" => image(b, a),
        "image_update" => image_update(b, a),
        "image_delete" => image_delete(b, a),
        "image_share" => image_share(b, a),
        "image_board" => image_board(b, a),
        "nsfw" => nsfw(b, a),
        "boards" => Ok(json!({ "boards": boards_json(b)? })),
        "board" => board(b, a),
        "board_create" => board_create(b, a),
        "board_update" => board_update(b, a),
        "board_delete" => board_delete(b, a),
        "board_share" => board_share(b, a),
        "boards_merge" => boards_merge(b, a),
        "peers" => peers(b),
        "peer_add" => peer_add(b, a),
        "peer_trust" => peer_trust(b, a),
        "peer_rename" => peer_rename(b, a),
        "peer_follow" => peer_follow(b, a),
        "peer_delete" => peer_delete(b, a),
        "discover_now" => discover_now(b),
        "downloads" => downloads(b),
        other => bail!("unknown operation {other}"),
    }
}

fn status() -> Result<Value> {
    let Some(b) = BRIDGE.get() else {
        let why = lock(&START_ERROR).clone().unwrap_or_default();
        return Ok(json!({ "started": false, "error": why }));
    };
    if b.node.is_locked() {
        return Ok(json!({
            "started": true,
            "locked": true,
            "protected": true,
            "setupDone": true,
            "link": "locked",
            "problem": ""
        }));
    }
    let settings = b.node.settings()?;
    let (link, problem) = match b.net.link_state() {
        LinkState::Locked => ("locked", String::new()),
        LinkState::Starting => ("starting", String::new()),
        LinkState::Online => ("online", String::new()),
        LinkState::Offline(why) => ("offline", why),
    };
    Ok(json!({
        "started": true,
        "locked": false,
        "protected": b.node.protection() != Protection::Unprotected,
        "setupDone": settings.setup_done,
        "link": link,
        "problem": problem,
        "samAddress": b.net.sam_address(),
        "myAddress": b.net.my_address(),
        "livePeers": b.net.live_peer_count(),
        "pins": b.node.feed_count()?,
        "library": b.node.image_count()?,
        "boards": b.node.boards()?.len()
    }))
}

fn unlock(b: &Bridge, a: &Value) -> Result<Value> {
    if let Err(e) = b.node.unlock(&str_arg(a, "passphrase")) {
        std::thread::sleep(Duration::from_secs(1));
        return Err(e);
    }
    Ok(json!({}))
}

fn setup(b: &Bridge, a: &Value) -> Result<Value> {
    let pass = str_arg(a, "passphrase");
    if !pass.is_empty() && b.node.protection() == Protection::Unprotected {
        b.node.protect_keys(&pass)?;
    }
    if flag(a, "addressBooks") {
        for url in spectra_core::discovery::DEFAULT_ADDRESS_BOOKS {
            b.node.add_address_book(url)?;
        }
    }
    let mut s = b.node.settings()?;
    apply_settings(&mut s, a)?;
    s.setup_done = true;
    b.node.save_settings(&s)?;
    b.net.set_sam_address(&s.sam_address);
    Ok(json!({}))
}

fn protect(b: &Bridge, a: &Value) -> Result<Value> {
    b.node.protect_keys(&str_arg(a, "passphrase"))?;
    Ok(json!({}))
}

fn change_passphrase(b: &Bridge, a: &Value) -> Result<Value> {
    b.node
        .change_passphrase(&str_arg(a, "old"), &str_arg(a, "passphrase"))?;
    Ok(json!({}))
}

fn timestamp_name(t: TimestampPrecision) -> &'static str {
    match t {
        TimestampPrecision::Hour => "hour",
        TimestampPrecision::Day => "day",
        TimestampPrecision::Exact => "exact",
    }
}

fn settings_json(b: &Bridge) -> Result<Value> {
    let s = b.node.settings()?;
    Ok(json!({
        "samAddress": s.sam_address,
        "samPinned": b.net.sam_address_pinned(),
        "httpProxy": s.http_proxy,
        "tunnelHops": s.tunnel_hops,
        "announceMe": s.announce_me,
        "displayName": s.display_name,
        "stripMetadata": s.strip_metadata,
        "timestampPrecision": timestamp_name(s.timestamp_precision),
        "shareNsfwList": s.share_nsfw_list,
        "discoverAuto": s.discover_auto,
        "nsfwMode": s.nsfw_mode.as_str(),
        "nsfwTags": s.nsfw_tags,
        "i2pName": s.i2p_name,
        "protected": b.node.protection() != Protection::Unprotected,
        "setupDone": s.setup_done
    }))
}

fn apply_settings(s: &mut Settings, a: &Value) -> Result<()> {
    if let Some(v) = a
        .get("samAddress")
        .and_then(Value::as_str)
        .filter(|v| !v.trim().is_empty())
    {
        s.sam_address = parse_host_port(v)
            .map_err(|e| anyhow!("The I2P router address isn't right: {e}"))?;
    }
    if let Some(v) = a
        .get("httpProxy")
        .and_then(Value::as_str)
        .filter(|v| !v.trim().is_empty())
    {
        s.http_proxy =
            parse_host_port(v).map_err(|e| anyhow!("The HTTP proxy address isn't right: {e}"))?;
    }
    if let Some(v) = a.get("tunnelHops").and_then(Value::as_u64) {
        s.tunnel_hops = v.min(3) as u8;
    }
    if let Some(v) = a.get("announceMe").and_then(Value::as_bool) {
        s.announce_me = v;
    }
    if let Some(v) = a.get("displayName").and_then(Value::as_str) {
        s.display_name = clean_name(v);
    }
    if let Some(v) = a.get("stripMetadata").and_then(Value::as_bool) {
        s.strip_metadata = v;
    }
    if let Some(v) = a.get("timestampPrecision").and_then(Value::as_str) {
        s.timestamp_precision = match v {
            "day" => TimestampPrecision::Day,
            "exact" => TimestampPrecision::Exact,
            _ => TimestampPrecision::Hour,
        };
    }
    if let Some(v) = a.get("shareNsfwList").and_then(Value::as_bool) {
        s.share_nsfw_list = v;
    }
    if let Some(v) = a.get("discoverAuto").and_then(Value::as_bool) {
        s.discover_auto = v;
    }
    if let Some(v) = a.get("nsfwMode").and_then(Value::as_str) {
        s.nsfw_mode = NsfwMode::parse(v);
    }
    if let Some(v) = a.get("nsfwTags").and_then(Value::as_str) {
        let tags: Vec<String> = v
            .split(',')
            .map(|t| t.trim().to_lowercase())
            .filter(|t| !t.is_empty() && t.len() <= 40)
            .take(50)
            .collect();
        s.nsfw_tags = tags.join(", ");
    }
    Ok(())
}

fn settings_save(b: &Bridge, a: &Value) -> Result<Value> {
    let hops_before = b.node.settings()?.tunnel_hops;
    let mut s = b.node.settings()?;
    apply_settings(&mut s, a)?;
    b.node.save_settings(&s)?;
    b.net.set_sam_address(&s.sam_address);
    if s.tunnel_hops != hops_before {
        b.net.restart_i2p_session();
    }
    settings_json(b)
}

fn peer_map(b: &Bridge) -> Result<HashMap<String, PeerRecord>> {
    Ok(b.node
        .peers()?
        .into_iter()
        .map(|p| (p.persona.clone(), p))
        .collect())
}

fn author(peers: &HashMap<String, PeerRecord>, persona: &str) -> String {
    peers
        .get(persona)
        .map(PeerRecord::label)
        .unwrap_or_else(|| word_name(persona))
}

fn reason_json(r: &Reason) -> Value {
    match r {
        Reason::None => json!({ "kind": "none" }),
        Reason::Match(tags) => json!({ "kind": "match", "tags": tags }),
        Reason::Related { tag, via } => json!({ "kind": "related", "tag": tag, "via": via }),
        Reason::Person => json!({ "kind": "person" }),
    }
}

fn taste_json(t: Option<Taste>) -> Value {
    match t {
        Some(t) => json!({ "top": t.top, "related": t.related, "leftOut": t.left_out }),
        None => Value::Null,
    }
}

fn card(
    b: &Bridge,
    peers: &HashMap<String, PeerRecord>,
    item: &FeedItem,
    blur: bool,
    why: &Reason,
) -> Result<Value> {
    Ok(json!({
        "persona": item.persona,
        "author": author(peers, &item.persona),
        "hash": item.hash,
        "preview": item.preview,
        "placeholder": hex::encode(&item.placeholder),
        "title": item.title,
        "tags": item.tags,
        "board": item.board,
        "width": item.width,
        "height": item.height,
        "firstSeen": item.first_seen,
        "saved": b.node.image(&item.hash)?.is_some(),
        "nsfw": blur,
        "reason": reason_json(why),
        "suggestion": why.is_suggestion()
    }))
}

fn feed(b: &Bridge, a: &Value) -> Result<Value> {
    let following = flag(a, "following");
    let q = str_arg(a, "q").trim().to_string();
    let mut settings = b.node.settings()?;
    let saved_sort = if following {
        settings.following_sort
    } else {
        settings.discover_sort
    };
    let sort = Sort::parse(&str_arg(a, "sort")).unwrap_or(saved_sort);
    if sort != saved_sort {
        if following {
            settings.following_sort = sort;
        } else {
            settings.discover_sort = sort;
        }
        b.node.save_settings(&settings)?;
    }
    let page = a.get("page").and_then(Value::as_u64).unwrap_or(0) as usize;
    let asked_seed = a.get("seed").and_then(Value::as_u64);
    let (seed, demote) = {
        let mut memory = lock(&b.feed_memory);
        let (seed, demote) = memory.demote_for(asked_seed, following);
        let demote = if sort == Sort::Mixed {
            demote
        } else {
            HashSet::new()
        };
        (seed, demote)
    };
    let view = b.node.feed_view(
        &FeedViewQuery {
            following,
            q: q.clone(),
            sort,
            seed,
            limit: PAGE,
            offset: page * PAGE,
        },
        &demote,
    )?;
    if sort == Sort::Mixed && page == 0 && asked_seed.is_none() && q.is_empty() {
        lock(&b.feed_memory).last_first[following as usize] = view
            .items
            .iter()
            .take(30)
            .map(|(i, _)| i.hash.clone())
            .collect();
    }
    let peers = peer_map(b)?;
    let mut cards = Vec::with_capacity(view.items.len());
    let mut hidden = 0usize;
    for (item, why) in &view.items {
        let nsfw = b.node.is_nsfw(&item.hash)?;
        if nsfw && settings.nsfw_mode == NsfwMode::Hide {
            hidden += 1;
            continue;
        }
        let blur = nsfw && settings.nsfw_mode == NsfwMode::Blur;
        cards.push(card(b, &peers, item, blur, why)?);
    }
    Ok(json!({
        "items": cards,
        "more": view.more,
        "seed": seed,
        "page": page,
        "hidden": hidden,
        "matching": view.matching,
        "total": b.node.feed_count()?,
        "follows": b.node.follows()?.len(),
        "taste": taste_json(view.taste)
    }))
}

fn feed_refresh(b: &Bridge) -> Result<Value> {
    let net = b.net.clone();
    b.runtime.spawn(async move {
        let _ = net.refresh_feed().await;
    });
    Ok(json!({ "started": true }))
}

fn pin(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    let hash = str_arg(a, "hash");
    check_persona(&persona)?;
    check_hash(&hash)?;
    let item = b
        .node
        .feed_item(&persona, &hash)?
        .context("This pin is no longer in your cache")?;
    let settings = b.node.settings()?;
    let nsfw = b.node.is_nsfw(&hash)?;
    let blur = nsfw && settings.nsfw_mode != NsfwMode::Show;
    let peers = peer_map(b)?;
    let followed = b.node.follows()?.contains(&persona);
    let peer = peers.get(&persona);
    Ok(json!({
        "card": card(b, &peers, &item, blur, &Reason::None)?,
        "size": item.size,
        "addr": peer.map(|p| p.addr.clone()).unwrap_or_default(),
        "fingerprint": fingerprint_hex(&persona),
        "followed": followed,
        "trust": peer.map(|p| p.trust.as_str()).unwrap_or("stranger"),
        "boards": boards_json(b)?
    }))
}

async fn wait_for_save(node: &Spectra, net: &Net, hash: &str) -> Value {
    let started = Instant::now();
    loop {
        if matches!(node.image(hash), Ok(Some(_))) {
            return json!({ "saved": true, "hash": hash });
        }
        let state = net
            .downloads
            .snapshot()
            .into_iter()
            .find(|d| d.hash == hash)
            .map(|d| d.state);
        match state {
            Some(DlState::Done) => return json!({ "saved": true, "hash": hash }),
            Some(DlState::Failed(e)) => {
                return json!({ "saved": false, "hash": hash, "error": e });
            }
            _ => {}
        }
        if started.elapsed() > Duration::from_secs(120) {
            return json!({
                "saved": false,
                "pending": true,
                "hash": hash,
                "error": "Still downloading. It will appear in your library when it's done."
            });
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
}

fn save_pin(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    let hash = str_arg(a, "hash");
    check_persona(&persona)?;
    check_hash(&hash)?;
    let peer = b
        .node
        .peer(&persona)?
        .context("This person is no longer in your peers")?;
    let title = str_arg(a, "title").trim().to_string();
    let tags = split_tags(&str_arg(a, "tags"));
    let new_board = str_arg(a, "newBoard").trim().to_string();
    let chosen = str_arg(a, "board");
    let board = if !new_board.is_empty() {
        Some(b.node.create_board(&new_board, "")?)
    } else if !chosen.is_empty() && b.node.board(&chosen)?.is_some() {
        Some(chosen)
    } else {
        None
    };
    let net = b.net.clone();
    let node = b.node.clone();
    let wait_hash = hash.clone();
    Ok(b.runtime.block_on(async move {
        net.spawn_download(
            peer,
            SaveRequest {
                hash,
                title,
                tags,
                board,
            },
        );
        wait_for_save(&node, &net, &wait_hash).await
    }))
}

fn image_json(b: &Bridge, r: &ImageRecord) -> Result<Value> {
    Ok(json!({
        "hash": r.hash,
        "preview": r.preview,
        "mime": r.mime,
        "width": r.width,
        "height": r.height,
        "size": r.size,
        "title": r.title,
        "note": r.note,
        "originalName": r.original_name,
        "addedAt": r.added_at,
        "stripped": r.stripped,
        "placeholder": hex::encode(&r.placeholder),
        "share": r.share.as_str(),
        "tags": r.tags,
        "source": r.source,
        "nsfw": b.node.is_nsfw(&r.hash)?
    }))
}

fn library(b: &Bridge, a: &Value) -> Result<Value> {
    let q = str_arg(a, "q").trim().to_string();
    let page = a.get("page").and_then(Value::as_u64).unwrap_or(0) as u32;
    let limit = PAGE as u32;
    let rows = b.node.images(
        (!q.is_empty()).then_some(q.as_str()),
        limit + 1,
        page * limit,
    )?;
    let more = rows.len() as u32 > limit;
    let images = rows
        .iter()
        .take(limit as usize)
        .map(|r| image_json(b, r))
        .collect::<Result<Vec<_>>>()?;
    Ok(json!({ "images": images, "more": more, "total": b.node.image_count()? }))
}

fn image(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    let img = b
        .node
        .image(&hash)?
        .context("That image isn't in your library")?;
    let pinned: HashSet<String> = b.node.boards_containing(&hash)?.into_iter().collect();
    let boards: Vec<Value> = b
        .node
        .boards()?
        .iter()
        .map(|bd| json!({ "id": bd.id, "title": bd.title, "pinned": pinned.contains(&bd.id) }))
        .collect();
    Ok(json!({ "image": image_json(b, &img)?, "boards": boards }))
}

fn image_update(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    b.node.update_image(
        &hash,
        &str_arg(a, "title"),
        &str_arg(a, "note"),
        &str_arg(a, "tags"),
    )?;
    Ok(json!({}))
}

fn image_delete(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    b.node.delete_image(&hash)?;
    Ok(json!({}))
}

fn image_share(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    b.node
        .set_image_share(&hash, Share::parse(&str_arg(a, "share")))?;
    Ok(json!({}))
}

fn image_board(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    let board = str_arg(a, "board");
    if flag(a, "remove") {
        b.node.remove_from_board(&board, &hash)?;
        return Ok(json!({}));
    }
    let new_board = str_arg(a, "newBoard").trim().to_string();
    let target = if !new_board.is_empty() {
        b.node.create_board(&new_board, "")?
    } else if !board.is_empty() {
        board
    } else {
        bail!("Pick a board or type a name for a new one.")
    };
    b.node.add_to_board(&target, &hash)?;
    Ok(json!({}))
}

fn nsfw(b: &Bridge, a: &Value) -> Result<Value> {
    let hash = str_arg(a, "hash");
    check_hash(&hash)?;
    b.node.set_nsfw(&hash, flag(a, "on"))?;
    Ok(json!({}))
}

fn board_json(bd: &Board) -> Value {
    json!({
        "id": bd.id,
        "title": bd.title,
        "description": bd.description,
        "itemCount": bd.item_count,
        "share": bd.share.as_str(),
        "covers": bd.covers,
        "createdAt": bd.created_at
    })
}

fn boards_json(b: &Bridge) -> Result<Vec<Value>> {
    Ok(b.node.boards()?.iter().map(board_json).collect())
}

fn board(b: &Bridge, a: &Value) -> Result<Value> {
    let id = str_arg(a, "id");
    let bd = b
        .node
        .board(&id)?
        .context("That board doesn't exist")?;
    let images = b
        .node
        .board_images(&id)?
        .iter()
        .map(|r| image_json(b, r))
        .collect::<Result<Vec<_>>>()?;
    Ok(json!({ "board": board_json(&bd), "images": images }))
}

fn board_create(b: &Bridge, a: &Value) -> Result<Value> {
    let title = str_arg(a, "title");
    if title.trim().is_empty() {
        bail!("A board needs a title.");
    }
    let id = b.node.create_board(&title, &str_arg(a, "description"))?;
    Ok(json!({ "id": id }))
}

fn board_update(b: &Bridge, a: &Value) -> Result<Value> {
    let id = str_arg(a, "id");
    let title = str_arg(a, "title");
    b.node.board(&id)?.context("That board doesn't exist")?;
    if title.trim().is_empty() {
        bail!("A board needs a title.");
    }
    b.node
        .update_board(&id, &title, &str_arg(a, "description"))?;
    Ok(json!({}))
}

fn board_delete(b: &Bridge, a: &Value) -> Result<Value> {
    b.node.delete_board(&str_arg(a, "id"))?;
    Ok(json!({}))
}

fn board_share(b: &Bridge, a: &Value) -> Result<Value> {
    let id = str_arg(a, "id");
    b.node.board(&id)?.context("That board doesn't exist")?;
    b.node
        .set_board_share(&id, Share::parse(&str_arg(a, "share")))?;
    Ok(json!({}))
}

fn boards_merge(b: &Bridge, a: &Value) -> Result<Value> {
    let into = str_arg(a, "into");
    let from: Vec<String> = a
        .get("from")
        .and_then(Value::as_array)
        .map(|v| {
            v.iter()
                .filter_map(|x| x.as_str().map(String::from))
                .filter(|x| *x != into)
                .collect()
        })
        .unwrap_or_default();
    if into.is_empty() || from.is_empty() {
        bail!("Pick the board to keep and at least one board to merge into it.");
    }
    let moved = b.node.merge_boards(&into, &from)?;
    Ok(json!({ "moved": moved }))
}

fn peer_json(p: &PeerRecord, followed: bool) -> Value {
    let online = p.last_error.is_empty() && p.last_seen.is_some_and(|t| now_secs() - t < 600);
    json!({
        "persona": p.persona,
        "label": p.label(),
        "nickname": p.nickname,
        "fingerprint": fingerprint_hex(&p.persona),
        "addr": p.addr,
        "trust": p.trust.as_str(),
        "source": p.source,
        "lastSeen": p.last_seen,
        "online": online,
        "error": p.last_error,
        "theirName": p.name,
        "followed": followed
    })
}

fn peers(b: &Bridge) -> Result<Value> {
    let all = b.node.peers()?;
    let followed: HashSet<String> = b.node.follows()?.into_iter().collect();
    let labels: HashMap<String, String> = all
        .iter()
        .map(|p| (p.persona.clone(), p.label()))
        .collect();
    let d = b.net.discovery_status();
    let failed: Vec<Value> = d
        .failed
        .iter()
        .take(20)
        .map(|(p, e)| {
            json!({
                "label": labels.get(p).cloned().unwrap_or_else(|| word_name(p)),
                "error": e
            })
        })
        .collect();
    Ok(json!({
        "peers": all.iter().map(|p| peer_json(p, followed.contains(&p.persona))).collect::<Vec<_>>(),
        "myAddress": b.net.my_address(),
        "reachable": b.net.is_reachable(),
        "discovery": {
            "running": d.running,
            "phase": d.phase,
            "asked": d.asked,
            "answered": d.answered,
            "new": d.new,
            "startedAt": d.started_at,
            "finishedAt": d.finished_at,
            "nextAt": d.next_at,
            "reseed": d.reseed,
            "failed": failed
        }
    }))
}

fn peer_add(b: &Bridge, a: &Value) -> Result<Value> {
    let trust = if flag(a, "friend") {
        Trust::Friend
    } else {
        Trust::Known
    };
    let rec = b.runtime.block_on(b.net.add_peer_any(
        &str_arg(a, "address"),
        &str_arg(a, "nickname"),
        trust,
    ))?;
    Ok(json!({ "persona": rec.persona, "label": rec.label() }))
}

fn peer_trust(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    check_persona(&persona)?;
    b.node
        .set_peer_trust(&persona, Trust::parse(&str_arg(a, "trust")))?;
    Ok(json!({}))
}

fn peer_rename(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    check_persona(&persona)?;
    b.node
        .set_peer_nickname(&persona, &clean_name(&str_arg(a, "nickname")))?;
    Ok(json!({}))
}

fn peer_follow(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    check_persona(&persona)?;
    let on = flag(a, "on");
    b.node.set_follow(&persona, on)?;
    if on {
        let net = b.net.clone();
        b.runtime.spawn(async move {
            let _ = net.refresh_feed_from(&persona).await;
        });
    }
    Ok(json!({}))
}

fn peer_delete(b: &Bridge, a: &Value) -> Result<Value> {
    let persona = str_arg(a, "persona");
    check_persona(&persona)?;
    b.node.delete_peer(&persona)?;
    Ok(json!({}))
}

fn discover_now(b: &Bridge) -> Result<Value> {
    let net = b.net.clone();
    let started = b.runtime.block_on(async move { net.force_discovery() });
    Ok(json!({ "started": started }))
}

fn downloads(b: &Bridge) -> Result<Value> {
    let items: Vec<Value> = b
        .net
        .downloads
        .snapshot()
        .into_iter()
        .map(|d| {
            let (state, error) = match d.state {
                DlState::Queued => ("queued", String::new()),
                DlState::Running => ("running", String::new()),
                DlState::Done => ("done", String::new()),
                DlState::Failed(e) => ("failed", e),
            };
            json!({
                "hash": d.hash,
                "title": d.title,
                "peer": d.peer,
                "state": state,
                "error": error,
                "done": d.done,
                "total": d.total
            })
        })
        .collect();
    Ok(json!({ "items": items, "active": b.net.downloads.active() }))
}

pub fn blob(kind: &str, persona: &str, hash: &str) -> Result<Vec<u8>> {
    guarded(|| {
        let b = bridge()?;
        if b.node.is_locked() {
            bail!("Spectra is locked");
        }
        match kind {
            "preview" => {
                check_hash(hash)?;
                b.node
                    .store()
                    .get(Kind::Preview, hash)?
                    .ok_or_else(|| anyhow!("not in your library"))
            }
            "blob" => {
                check_hash(hash)?;
                b.node
                    .store()
                    .get(Kind::Blob, hash)?
                    .ok_or_else(|| anyhow!("not in your library"))
            }
            "remote_preview" => {
                check_persona(persona)?;
                check_hash(hash)?;
                b.runtime.block_on(b.net.remote_preview(persona, hash))
            }
            "remote_full" => {
                check_persona(persona)?;
                check_hash(hash)?;
                b.runtime.block_on(b.net.fetch_full(persona, hash))
            }
            "placeholder" => {
                let bytes = hex::decode(hash)?;
                spectra_core::preview::render_placeholder(&bytes)
            }
            other => bail!("unknown image kind {other}"),
        }
    })
}

pub fn import(name: &str, tags: &str, board: &str, bytes: &[u8]) -> String {
    envelope(guarded(|| {
        let b = bridge()?;
        if b.node.is_locked() {
            bail!("Spectra is locked");
        }
        let board = (!board.is_empty()).then_some(board);
        let outcome = b.node.import(bytes, name, tags, board)?;
        Ok(json!({
            "hash": outcome.hash(),
            "added": matches!(outcome, ImportOutcome::Added(_))
        }))
    }))
}
