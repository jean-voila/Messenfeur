//! Recognize Instagram media links, including links in messages already stored as text.

use serde::{Deserialize, Serialize};
use url::Url;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ShareKind {
    Post,
    Reel,
    Story,
    Shared,
}

#[derive(Debug, Serialize)]
pub struct ShareTarget {
    pub kind: ShareKind,
    pub media_id: String,
    pub shortcode: String,
    pub story_owner: String,
    pub reel_id: String,
    pub carousel_child: String,
    pub carousel_index: u32,
}

#[derive(Debug)]
pub enum ShareLink {
    Media(ShareTarget),
    Redirect { kind: ShareKind, url: String },
}

impl ShareLink {
    pub fn kind(&self) -> ShareKind {
        match self {
            Self::Media(target) => target.kind,
            Self::Redirect { kind, .. } => *kind,
        }
    }
}

fn instagram_url(raw: &str) -> Option<Url> {
    let mut url = Url::parse(raw).ok()?;
    if matches!(url.host_str(), Some("l.instagram.com" | "l.facebook.com"))
        && url.scheme() == "https"
        && url.path() == "/l.php"
    {
        let (_, target) = url.query_pairs().find(|(name, _)| name == "u")?;
        url = Url::parse(&target).ok()?;
    }
    (matches!(
        url.host_str(),
        Some("instagram.com" | "www.instagram.com" | "m.instagram.com")
    ) && matches!(url.scheme(), "https" | "http")
        && url.port().is_none()
        && url.username().is_empty()
        && url.password().is_none())
    .then_some(url)
}

fn decimal(value: &str) -> bool {
    value.parse::<u64>().is_ok_and(|id| id > 0) && value.bytes().all(|byte| byte.is_ascii_digit())
}

fn shortcode_id(code: &str) -> Option<u64> {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    code.bytes()
        .try_fold(0_u64, |id, byte| {
            let position = ALPHABET.iter().position(|&digit| digit == byte)? as u64;
            id.checked_mul(64)?.checked_add(position)
        })
        .filter(|id| *id > 0)
}

fn media_kind(segment: &str) -> Option<ShareKind> {
    match segment {
        "p" | "tv" => Some(ShareKind::Post),
        "reel" | "reels" => Some(ShareKind::Reel),
        _ => None,
    }
}

fn username(value: &str) -> bool {
    !value.is_empty()
        && value.len() <= 30
        && value
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'.')
}

fn share_redirect(path: &str, token: &str, kind: ShareKind) -> Option<ShareLink> {
    if token.is_empty()
        || !token
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    {
        return None;
    }
    Some(ShareLink::Redirect {
        kind,
        url: format!("https://www.instagram.com{path}"),
    })
}

pub fn parse_share(raw: &str) -> Option<ShareLink> {
    let url = instagram_url(raw.trim())?;
    let path: Vec<_> = url
        .path()
        .trim_end_matches('/')
        .trim_start_matches('/')
        .split('/')
        .collect();
    let query = |name: &str| {
        url.query_pairs()
            .find(|(key, value)| key == name && decimal(value))
            .map_or_else(String::new, |(_, value)| value.into_owned())
    };
    let (kind, media_id, shortcode, story_owner) = match path.as_slice() {
        ["stories", owner, id] if decimal(id) && *owner != "highlights" && username(owner) => {
            (ShareKind::Story, (*id).to_owned(), "", *owner)
        }
        ["share", token] => return share_redirect(url.path(), token, ShareKind::Shared),
        ["share", category, token] => {
            return share_redirect(url.path(), token, media_kind(category)?);
        }
        [owner, category @ ("p" | "reel"), code] if username(owner) => (
            media_kind(category)?,
            shortcode_id(code)?.to_string(),
            *code,
            "",
        ),
        [category, code] if *code != "audio" => (
            media_kind(category)?,
            shortcode_id(code)?.to_string(),
            *code,
            "",
        ),
        _ => return None,
    };
    Some(ShareLink::Media(ShareTarget {
        kind,
        media_id,
        shortcode: shortcode.to_owned(),
        story_owner: story_owner.to_owned(),
        reel_id: query("reel_id"),
        carousel_child: query("carousel_share_child_media_id"),
        carousel_index: query("img_index").parse().unwrap_or_default(),
    }))
}

pub fn shares_in_text(text: &str) -> impl Iterator<Item = (&str, ShareKind)> {
    text.split_whitespace().filter_map(|word| {
        let url = word.trim_matches(|c: char| "()[]<>.,!?;:\"'".contains(c));
        Some((url, parse_share(url)?.kind()))
    })
}

#[derive(Debug, Deserialize)]
pub struct SharedMedia {
    pub author: String,
    pub caption: String,
    pub initial_index: u32,
    pub items: Vec<SharedMediaItem>,
}

#[derive(Debug, Deserialize)]
pub struct SharedMediaItem {
    pub url: String,
    pub video: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recognizes_existing_links_and_preserves_the_shared_carousel_child() {
        let Some(ShareLink::Media(post)) =
            parse_share("https://www.instagram.com/p/BC/?carousel_share_child_media_id=72")
        else {
            panic!("expected a post");
        };
        assert_eq!(post.kind, ShareKind::Post);
        assert_eq!(post.media_id, "66");
        assert_eq!(post.carousel_child, "72");
        assert!(matches!(
            parse_share("https://instagram.com/sample/reel/BB/"),
            Some(ShareLink::Media(ShareTarget {
                kind: ShareKind::Reel,
                ..
            }))
        ));
        assert!(matches!(
            parse_share("https://instagram.com/share/example/"),
            Some(ShareLink::Redirect {
                kind: ShareKind::Shared,
                ..
            })
        ));
        assert_eq!(
            parse_share("https://l.instagram.com/l.php?u=https%3A%2F%2Finstagram.com%2Fp%2FBB%2F")
                .map(|link| link.kind()),
            Some(ShareKind::Post)
        );
        assert_eq!(
            shares_in_text("Look (https://instagram.com/reel/BB/).").next(),
            Some(("https://instagram.com/reel/BB/", ShareKind::Reel))
        );
        assert!(matches!(
            parse_share("https://instagram.com/share/reel/example/"),
            Some(ShareLink::Redirect {
                kind: ShareKind::Reel,
                ..
            })
        ));
    }

    #[test]
    fn story_targets_keep_the_exact_item_and_optional_owner_id() {
        let Some(ShareLink::Media(story)) =
            parse_share("https://www.instagram.com/stories/sample.user/123/?reel_id=456")
        else {
            panic!("expected a story");
        };
        assert_eq!(story.kind, ShareKind::Story);
        assert_eq!(story.media_id, "123");
        assert_eq!(story.reel_id, "456");
        assert_eq!(story.story_owner, "sample.user");
    }

    #[test]
    fn ignores_profiles_ordinary_links_and_spoofed_hosts() {
        for url in [
            "https://www.instagram.com/sample/",
            "https://www.instagram.com/reels/audio/",
            "https://www.instagram.com/reels/audio/123/",
            "https://www.instagram.com/stories/highlights/123/",
            "https://instagram.com.example.org/p/BC/",
            "https://instagram.com@elsewhere.example/p/BC/",
            "https://example.org/reel/BC/",
            "https://instagram.com/p/zzzzzzzzzzzzzzzzz/",
        ] {
            assert!(parse_share(url).is_none(), "{url}");
        }
    }
}
