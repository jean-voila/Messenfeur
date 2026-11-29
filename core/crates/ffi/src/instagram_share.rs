use crate::{CoreError, CoreResult, MessenfeurCore};
use messenfeur_instagram::{ShareKind, ShareLink, SharedMedia, parse_share, shares_in_text};
use messenfeur_model::{AccountId, Service};

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InstagramShareKind {
    Post,
    Reel,
    Story,
    Shared,
}

impl From<ShareKind> for InstagramShareKind {
    fn from(kind: ShareKind) -> Self {
        match kind {
            ShareKind::Post => Self::Post,
            ShareKind::Reel => Self::Reel,
            ShareKind::Story => Self::Story,
            ShareKind::Shared => Self::Shared,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct InstagramShareLink {
    pub url: String,
    pub kind: InstagramShareKind,
}

#[uniffi::export]
pub fn instagram_share_link(url: String) -> Option<InstagramShareLink> {
    let kind = parse_share(&url)?.kind().into();
    Some(InstagramShareLink { url, kind })
}

#[uniffi::export]
pub fn instagram_shares_in_text(text: String) -> Vec<InstagramShareLink> {
    shares_in_text(&text)
        .map(|(url, kind)| InstagramShareLink {
            url: url.to_owned(),
            kind: kind.into(),
        })
        .collect()
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct InstagramSharedMedia {
    pub kind: InstagramShareKind,
    pub author: String,
    pub caption: String,
    pub initial_index: u32,
    pub items: Vec<InstagramSharedMediaItem>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct InstagramSharedMediaItem {
    pub url: String,
    pub video: bool,
}

#[uniffi::export]
impl MessenfeurCore {
    /// Resolves fresh media references with the conversation's Instagram account. Blocks on the network.
    pub fn load_instagram_share(
        &self,
        account_id: String,
        url: String,
    ) -> CoreResult<Option<InstagramSharedMedia>> {
        let account = AccountId::parse(&account_id)
            .filter(|id| id.service() == Service::Instagram)
            .ok_or_else(|| CoreError::InvalidArgument {
                detail: "An Instagram account is required".into(),
            })?;
        let link = parse_share(&url).ok_or_else(|| CoreError::InvalidArgument {
            detail: "Not an Instagram media link".into(),
        })?;
        let client = self
            .instagram
            .client(&account)
            .ok_or_else(|| CoreError::Network {
                detail: "Instagram is not connected".into(),
            })?;
        let target = match link {
            ShareLink::Media(target) => target,
            ShareLink::Redirect { url, .. } => {
                let canonical: Option<String> = client
                    .call("share.redirect", &serde_json::json!({ "url": url }))
                    .map_err(crate::instagram::instagram_error)?;
                match canonical.as_deref().and_then(parse_share) {
                    Some(ShareLink::Media(target)) => target,
                    _ => return Ok(None),
                }
            }
        };
        let kind = target.kind.into();
        let media: Option<SharedMedia> = client
            .call(
                "share.load",
                &serde_json::to_value(target).expect("share target serializes"),
            )
            .map_err(crate::instagram::instagram_error)?;
        Ok(media.map(|media| InstagramSharedMedia {
            kind,
            author: media.author,
            caption: media.caption,
            initial_index: media.initial_index,
            items: media
                .items
                .into_iter()
                .map(|item| InstagramSharedMediaItem {
                    url: item.url,
                    video: item.video,
                })
                .collect(),
        }))
    }
}
