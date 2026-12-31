//! The picture behind the Echo Show's clock. Kept here, cut to the Show's screen; the Show fetches it when it changes.

use image::ImageDecoder;
use sha2::Digest;
use std::path::{Path, PathBuf};

/// The Echo Show 5's screen.
const SCREEN: (u32, u32) = (960, 480);

fn file() -> PathBuf {
    crate::pairing::data_dir().join("wallpaper.jpg")
}

pub fn image() -> Option<Vec<u8>> {
    std::fs::read(file()).ok()
}

/// Names the picture's contents, so the Show can tell it has changed.
pub fn hash() -> Option<String> {
    image().map(|jpeg| hex::encode(&sha2::Sha256::digest(jpeg)[..8]))
}

pub fn store(source: &Path) -> Result<(), String> {
    let jpeg = fitted(source).map_err(|_| "That file isn't a picture HomeDeck can read (PNG, JPEG, WebP or BMP).".to_string())?;
    std::fs::create_dir_all(crate::pairing::data_dir()).map_err(|e| e.to_string())?;
    crate::pairing::write_file(&file(), jpeg).map_err(|e| e.to_string())
}

/// Fills the screen, cutting off what doesn't fit.
fn fitted(source: &Path) -> image::ImageResult<Vec<u8>> {
    let mut decoder = image::ImageReader::open(source)?.with_guessed_format()?.into_decoder()?;
    let turned = decoder.orientation()?; // phones save photos sideways and say so
    let mut picture = image::DynamicImage::from_decoder(decoder)?;
    picture.apply_orientation(turned);
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 90)
        .encode_image(&picture.resize_to_fill(SCREEN.0, SCREEN.1, image::imageops::FilterType::Lanczos3).to_rgb8())?;
    Ok(jpeg)
}

#[cfg(test)]
mod tests {
    #[test]
    fn any_picture_fills_the_screen() {
        let path = std::env::temp_dir().join(format!("homedeck-wallpaper-{}.png", std::process::id()));
        image::RgbaImage::new(30, 90).save(&path).unwrap();
        let fitted = super::fitted(&path);
        image::RgbaImage::new(300, 20).save_with_format(&path, image::ImageFormat::WebP).unwrap();
        let webp = super::fitted(&path); // named .png: the contents decide
        std::fs::write(&path, "not a picture").unwrap();
        let refused = super::fitted(&path);
        std::fs::remove_file(&path).unwrap();
        for jpeg in [fitted.unwrap(), webp.unwrap()] {
            let picture = image::load_from_memory(&jpeg).unwrap();
            assert_eq!((picture.width(), picture.height()), super::SCREEN);
        }
        assert!(refused.is_err());
    }
}
