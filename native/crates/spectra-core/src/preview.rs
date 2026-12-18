
use anyhow::Result;
use image::{DynamicImage, GenericImageView, Rgb, RgbImage, imageops::FilterType};

pub const PREVIEW_WIDTH: u32 = 480;
const MAX_PREVIEW_HEIGHT: u32 = 1440;
const QUALITY: u8 = 78;

pub struct Preview {
    pub width: u32,
    pub height: u32,
    pub jpeg: Vec<u8>,

    pub placeholder: Vec<u8>,
}

pub fn placeholder(img: &DynamicImage) -> Vec<u8> {
    let small = img.thumbnail(100, 100).to_rgba8();
    thumbhash::rgba_to_thumb_hash(
        small.width() as usize,
        small.height() as usize,
        small.as_raw(),
    )
}

const MAX_SIDE: u32 = 20_000;

const MAX_DECODE_BYTES: u64 = 512 * 1024 * 1024;
const MAX_PIXELS: u64 = 120_000_000;

fn limits() -> image::Limits {
    let mut l = image::Limits::default();
    l.max_image_width = Some(MAX_SIDE);
    l.max_image_height = Some(MAX_SIDE);
    l.max_alloc = Some(MAX_DECODE_BYTES);
    l
}

fn reader(bytes: &[u8]) -> Result<image::ImageReader<std::io::Cursor<&[u8]>>> {
    let mut r = image::ImageReader::new(std::io::Cursor::new(bytes)).with_guessed_format()?;
    r.limits(limits());
    Ok(r)
}

pub fn decode(bytes: &[u8]) -> Result<DynamicImage> {
    let (w, h) = reader(bytes)?.into_dimensions()?;

    if w as u64 * h as u64 > MAX_PIXELS {
        anyhow::bail!("image is too large ({w}×{h})");
    }
    Ok(reader(bytes)?.decode()?)
}

pub fn placeholder_from_bytes(bytes: &[u8]) -> Result<Vec<u8>> {
    Ok(placeholder(&decode(bytes)?))
}

pub fn render_placeholder(hash: &[u8]) -> Result<Vec<u8>> {
    if hash.len() < 5 || hash.len() > 64 {
        anyhow::bail!("not a placeholder");
    }
    let (w, h, rgba) =
        thumbhash::thumb_hash_to_rgba(hash).map_err(|_| anyhow::anyhow!("bad placeholder"))?;
    let img = image::RgbaImage::from_raw(w as u32, h as u32, rgba)
        .ok_or_else(|| anyhow::anyhow!("bad size"))?;
    let mut out = Vec::new();
    img.write_to(&mut std::io::Cursor::new(&mut out), image::ImageFormat::Png)?;
    Ok(out)
}

pub fn make_preview(bytes: &[u8]) -> Result<Preview> {
    let img = decode(bytes)?;
    let (width, height) = img.dimensions();
    let placeholder = placeholder(&img);
    let small = if width > PREVIEW_WIDTH || height > MAX_PREVIEW_HEIGHT {
        img.resize(PREVIEW_WIDTH, MAX_PREVIEW_HEIGHT, FilterType::Triangle)
    } else {
        img
    };
    let rgb = flatten(&small);
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, QUALITY).encode_image(&rgb)?;
    Ok(Preview {
        width,
        height,
        jpeg,
        placeholder,
    })
}

fn flatten(img: &DynamicImage) -> RgbImage {
    let rgba = img.to_rgba8();
    let bg = [244u16, 242, 238];
    RgbImage::from_fn(rgba.width(), rgba.height(), |x, y| {
        let p = rgba.get_pixel(x, y).0;
        let a = p[3] as u16;
        let mix = |c: u8, b: u16| ((c as u16 * a + b * (255 - a)) / 255) as u8;
        Rgb([mix(p[0], bg[0]), mix(p[1], bg[1]), mix(p[2], bg[2])])
    })
}
