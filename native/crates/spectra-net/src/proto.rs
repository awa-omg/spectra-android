
use anyhow::{Result, bail};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use serde_bytes::ByteBuf;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

pub const PROTOCOL_VERSION: u32 = 2;

pub const MAX_FRAME: usize = 2 * 1024 * 1024;

pub const CHUNK_SIZE: u64 = 256 * 1024;

pub async fn write_frame<W: AsyncWrite + Unpin, T: Serialize>(w: &mut W, msg: &T) -> Result<()> {
    let mut buf = Vec::new();
    ciborium::into_writer(msg, &mut buf)?;
    if buf.len() > MAX_FRAME {
        bail!("frame too large");
    }
    w.write_u32(buf.len() as u32).await?;
    w.write_all(&buf).await?;
    w.flush().await?;
    Ok(())
}

pub async fn read_frame<R: AsyncRead + Unpin, T: DeserializeOwned>(r: &mut R) -> Result<T> {
    let len = r.read_u32().await? as usize;
    if len > MAX_FRAME {
        bail!("peer sent a frame of {len} bytes, over the limit");
    }
    let mut buf = vec![0u8; len];
    r.read_exact(&mut buf).await?;
    Ok(ciborium::from_reader(buf.as_slice())?)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Hello {
    pub magic: String,
    pub version: u32,
    pub network: String,
    pub persona: ByteBuf,
    pub nonce: ByteBuf,

    pub address: String,

    pub announce_ok: bool,

    pub age_recipient: String,

    #[serde(default)]
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Auth {
    pub signature: ByteBuf,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum Request {
    Ping,

    ListShared,
    GetManifest {
        id: String,
    },
    GetPreview {
        hash: String,
    },
    GetBlobInfo {
        hash: String,
    },
    GetChunk {
        hash: String,
        index: u32,
    },
    PeerExchange,

    Message {
        ciphertext: ByteBuf,
        signature: ByteBuf,
    },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BoardSummary {
    pub board_id: String,
    pub manifest: String,
    pub title: String,
    pub description: String,
    pub item_count: u32,
    pub covers: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LooseImage {
    pub hash: String,
    pub preview: String,
    pub placeholder: ByteBuf,
    pub title: String,
    pub tags: Vec<String>,
    pub width: u32,
    pub height: u32,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerAnnouncement {
    pub persona: String,
    pub addr: String,

    #[serde(default)]
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum Response {
    Pong,
    Shared {
        boards: Vec<BoardSummary>,
        loose: Vec<LooseImage>,
    },
    Manifest(ByteBuf),
    Preview(ByteBuf),
    BlobInfo {
        size: u64,
        chunk_size: u64,
        chunks: Vec<ByteBuf>,
    },
    Chunk(ByteBuf),
    Peers(Vec<PeerAnnouncement>),

    NotFound,
    Delivered,
    Refused(String),
    Error(String),
}
