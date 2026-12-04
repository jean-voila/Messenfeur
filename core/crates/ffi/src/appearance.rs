//! How conversations look, and the spaces they are sorted into.
//!
//! A conversation's look has three parts: its theme, the colors of its bubbles and its
//! wallpaper. Each part comes from the first of: this device's choice for that part, the theme
//! chosen on this device, the theme the service shows to everyone in the conversation
//! (Instagram's), the app's own look. Choices made here stay on this device; only a theme set
//! with [`MessenfeurCore::set_shared_theme`] reaches the service and the other people.

use crate::{conversation_key, now_ms, ConversationRef, CoreChange, CoreError, CoreResult, MessenfeurCore};
use messenfeur_model::{ConversationLook, Service, Space};
use serde::{Deserialize, Serialize};

/// Prefix of the core's own wallpaper pictures in media references.
pub const WALLPAPER_IMAGE_PREFIX: &str = "wallpaper-image:";
/// Prefix of the pictures bundled with the apps.
pub const ASSET_PREFIX: &str = "asset:";

const INSTAGRAM_THEME: &str = "instagram:";
/// No theme on this device, even where the service shows one.
pub const NO_THEME: &str = "messenfeur:none";
const NO_WALLPAPER: &str = "wallpaper:none";
/// Instagram's catalog is loaded again after this long.
const CATALOG_MAX_AGE_MS: i64 = 3 * 24 * 3600 * 1000;
/// A conversation's shared theme is read again when it is opened after this long.
const SHARED_THEME_MAX_AGE_MS: i64 = 6 * 3600 * 1000;

/// Colors of message bubbles, ARGB.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct BubbleColorsRecord {
    /// The account's own bubbles: one color, or a gradient from the top of the screen to the
    /// bottom, as Instagram draws it.
    pub outgoing: Vec<u32>,
    pub outgoing_text: u32,
    pub incoming: u32,
    pub incoming_text: u32,
    /// Send button, links and read marks.
    pub accent: u32,
}

/// What is drawn behind the messages.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum WallpaperRecord {
    Color { color: u32 },
    /// Colors from the top to the bottom of the screen.
    Gradient { colors: Vec<u32> },
    /// A picture: bundled with the apps (`asset:<path>`), kept by the core
    /// (`wallpaper-image:<id>`, loaded with `load_media`), or a link to download once and hand
    /// back with [`MessenfeurCore::keep_wallpaper_image`] under `keep_as`.
    Picture { reference: String, color: u32, keep_as: Option<String> },
}

/// One appearance (light or dark). `None` parts take the app's own look.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LookRecord {
    pub bubbles: Option<BubbleColorsRecord>,
    pub wallpaper: Option<WallpaperRecord>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ThemeOrigin {
    Messenfeur,
    Instagram,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ThemeRecord {
    /// `messenfeur:<name>` or `instagram:<id>`. The apps name Messenfeur's themes in their
    /// language from the part after the colon; `name` is the English name.
    pub id: String,
    pub name: String,
    pub subtitle: Option<String>,
    pub origin: ThemeOrigin,
    pub light: LookRecord,
    pub dark: LookRecord,
    /// Small picture of the theme (Instagram's), a link.
    pub icon: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PaletteRecord {
    /// `palette:<name>`.
    pub id: String,
    pub name: String,
    pub light: BubbleColorsRecord,
    pub dark: BubbleColorsRecord,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct WallpaperOptionRecord {
    /// `wallpaper:<name>`, `wallpaper:none`, or `photo:<id>` for the person's own photo.
    pub id: String,
    pub name: String,
    pub light: Option<WallpaperRecord>,
    pub dark: Option<WallpaperRecord>,
}

/// Everything the person may choose from.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AppearanceCatalogRecord {
    /// Instagram's themes, once an Instagram account loaded them. They may be used anywhere,
    /// on this device only, and set as the shared theme of an Instagram conversation.
    pub instagram: Vec<ThemeRecord>,
    /// Instagram's own look, to set back as a conversation's shared theme (`instagram:<id>`).
    pub instagram_default: Option<String>,
    pub themes: Vec<ThemeRecord>,
    pub palettes: Vec<PaletteRecord>,
    pub wallpapers: Vec<WallpaperOptionRecord>,
}

/// A conversation's look: the choices, and what they make in each appearance.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ConversationAppearanceRecord {
    /// This device's choices (ids from the catalog).
    pub theme: Option<String>,
    pub palette: Option<String>,
    pub wallpaper: Option<String>,
    /// The theme the service shows to everyone in the conversation, unless it is the default.
    pub shared_theme: Option<String>,
    /// The service lets the account set a shared theme here (Instagram).
    pub can_share: bool,
    /// The wallpaper is dimmed behind the messages.
    pub dim: bool,
    pub light: LookRecord,
    pub dark: LookRecord,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SpaceRecord {
    pub id: String,
    pub name: String,
    /// An emoji, or `icon:<name>` for one of the apps' icons.
    pub symbol: String,
    /// ARGB.
    pub color: u32,
    /// Conversations of the space with unread messages.
    pub unread: u32,
}

// Catalogs

const WHITE: u32 = 0xFFFF_FFFF;
const INK: u32 = 0xFF11_1114;

/// Relative luminance of an ARGB color, 0 to 1.
pub(crate) fn luminance(color: u32) -> f64 {
    let channel = |shift: u32| {
        let value = f64::from((color >> shift) & 0xFF) / 255.0;
        if value <= 0.03928 { value / 12.92 } else { ((value + 0.055) / 1.055).powf(2.4) }
    };
    0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

/// Text color readable on all of `colors`.
fn text_on(colors: &[u32]) -> u32 {
    let average = colors.iter().map(|color| luminance(*color)).sum::<f64>() / colors.len().max(1) as f64;
    if average > 0.4 { INK } else { WHITE }
}

/// Mixes `color` toward `other` by `amount` (0 to 1).
fn mix(color: u32, other: u32, amount: f64) -> u32 {
    let channel = |shift: u32| {
        let a = f64::from((color >> shift) & 0xFF);
        let b = f64::from((other >> shift) & 0xFF);
        ((a + (b - a) * amount).round() as u32) << shift
    };
    0xFF00_0000 | channel(16) | channel(8) | channel(0)
}

fn bubbles(outgoing: &[u32], dark: bool) -> BubbleColorsRecord {
    let first = outgoing.first().copied().unwrap_or(0xFF7C_86F2);
    // The accent must stand out from the background of the appearance.
    let accent = if dark && luminance(first) < 0.08 {
        mix(first, WHITE, 0.45)
    } else if !dark && luminance(first) > 0.6 {
        mix(first, INK, 0.45)
    } else {
        first
    };
    BubbleColorsRecord {
        outgoing: outgoing.to_vec(),
        outgoing_text: text_on(outgoing),
        incoming: if dark { 0xFF2A_2A30 } else { 0xFFEC_ECF1 },
        incoming_text: if dark { 0xFFE5_E4EA } else { INK },
        accent,
    }
}

/// Messenfeur's bubble palettes: name and colors from the top of the screen to the bottom.
const PALETTES: &[(&str, &str, &[u32])] = &[
    ("ocean", "Ocean", &[0xFF2F_80ED, 0xFF15_4FC4]),
    ("lagoon", "Lagoon", &[0xFF00_8F94, 0xFF00_6680]),
    ("forest", "Forest", &[0xFF2C_9154, 0xFF1D_7543]),
    ("lime", "Lime", &[0xFFD6_FF3D, 0xFFA3_DA1F]),
    ("gold", "Gold", &[0xFFFF_C83D, 0xFFF2_9A0B]),
    ("sunset", "Sunset", &[0xFFE8_5C24, 0xFFCC_3558]),
    ("ember", "Ember", &[0xFFFF_5A36, 0xFFB8_2318]),
    ("rose", "Rose", &[0xFFDF_4F88, 0xFFC2_386D]),
    ("berry", "Berry", &[0xFFD0_2E7A, 0xFF7E_2BB0]),
    ("lavender", "Lavender", &[0xFF7A_69EE, 0xFF56_42D6]),
    ("aurora", "Aurora", &[0xFF10_A090, 0xFF5B_4BD8, 0xFFA3_3AC6]),
    ("graphite", "Graphite", &[0xFF62_6270, 0xFF3A_3A44]),
];

/// Messenfeur's gradient wallpapers: name, light colors, dark colors.
const GRADIENTS: &[(&str, &str, &[u32], &[u32])] = &[
    ("dawn", "Dawn", &[0xFFFF_E3CF, 0xFFFA_D3E1, 0xFFE4_D9FF], &[0xFF2A_1838, 0xFF4E_2245, 0xFF6E_3A33]),
    ("lagoon", "Lagoon", &[0xFFD8_F4F0, 0xFFC4_E9F2, 0xFFE6_F5FF], &[0xFF03_1E25, 0xFF05_3A45, 0xFF08_5A5C]),
    ("aurora", "Aurora", &[0xFFE2_FAF1, 0xFFE5_E3FF, 0xFFF6_E7FF], &[0xFF05_171C, 0xFF0B_3533, 0xFF26_1842]),
    ("ember", "Ember", &[0xFFFF_EEE4, 0xFFFF_DDCC, 0xFFFF_EAD8], &[0xFF17_0909, 0xFF33_100E, 0xFF4E_1A0C]),
    ("mist", "Mist", &[0xFFF3_F4F8, 0xFFE2_E4EB], &[0xFF15_161B, 0xFF25_272F]),
    ("night", "Night", &[0xFFE9_EBFF, 0xFFD3_D6FF], &[0xFF05_061C, 0xFF0D_1052, 0xFF1C_1F8A]),
];

/// Public-domain pictures bundled with the apps (see `design/wallpapers/CREDITS.md`): name,
/// English name, the picture's dominant color.
const PICTURES: &[(&str, &str, u32)] = &[
    ("wave", "The Great Wave", 0xFFE6_DCC4),
    ("fuji", "Red Fuji", 0xFF5C_7FA0),
    ("shower", "Sudden Shower", 0xFF4F_5B52),
    ("fireworks", "Fireworks", 0xFF1E_2430),
    ("starry", "Starry Night", 0xFF1F_3A6E),
    ("lilies", "Water Lilies", 0xFF4D_6B5A),
    ("marble", "Blue Marble", 0xFF04_0608),
];

/// Messenfeur's themes: name, English name, palette, wallpaper.
const THEMES: &[(&str, &str, &str, &str)] = &[
    ("night", "Night", "lavender", "night"),
    ("wave", "Great Wave", "ocean", "wave"),
    ("fuji", "Red Fuji", "ember", "fuji"),
    ("shower", "Sudden Shower", "graphite", "shower"),
    ("fireworks", "Fireworks", "gold", "fireworks"),
    ("starry", "Starry Night", "gold", "starry"),
    ("lilies", "Water Lilies", "lagoon", "lilies"),
    ("marble", "Blue Marble", "ocean", "marble"),
    ("dawn", "Dawn", "sunset", "dawn"),
    ("aurora", "Aurora", "aurora", "aurora"),
    ("ember", "Ember", "ember", "ember"),
    ("mist", "Mist", "graphite", "mist"),
];

fn palette(name: &str) -> Option<PaletteRecord> {
    PALETTES.iter().find(|(id, ..)| *id == name).map(|(id, english, colors)| PaletteRecord {
        id: format!("palette:{id}"),
        name: (*english).to_owned(),
        light: bubbles(colors, false),
        dark: bubbles(colors, true),
    })
}

fn wallpaper_option(name: &str) -> Option<WallpaperOptionRecord> {
    if let Some((id, english, light, dark)) = GRADIENTS.iter().find(|(id, ..)| *id == name) {
        return Some(WallpaperOptionRecord {
            id: format!("wallpaper:{id}"),
            name: (*english).to_owned(),
            light: Some(WallpaperRecord::Gradient { colors: light.to_vec() }),
            dark: Some(WallpaperRecord::Gradient { colors: dark.to_vec() }),
        });
    }
    PICTURES.iter().find(|(id, ..)| *id == name).map(|(id, english, color)| {
        let picture = WallpaperRecord::Picture { reference: format!("{ASSET_PREFIX}wallpapers/{id}.jpg"), color: *color, keep_as: None };
        WallpaperOptionRecord {
            id: format!("wallpaper:{id}"),
            name: (*english).to_owned(),
            light: Some(picture.clone()),
            dark: Some(picture),
        }
    })
}

fn messenfeur_theme(name: &str) -> Option<ThemeRecord> {
    let (id, english, palette_name, wallpaper_name) = THEMES.iter().find(|(id, ..)| *id == name)?;
    let palette = palette(palette_name)?;
    let wallpaper = wallpaper_option(wallpaper_name)?;
    Some(ThemeRecord {
        id: format!("messenfeur:{id}"),
        name: (*english).to_owned(),
        subtitle: None,
        origin: ThemeOrigin::Messenfeur,
        light: LookRecord { bubbles: Some(palette.light), wallpaper: wallpaper.light },
        dark: LookRecord { bubbles: Some(palette.dark), wallpaper: wallpaper.dark },
        icon: None,
    })
}

/// Instagram's catalog as the Go library gives it.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub(crate) struct InstagramTheme {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default)]
    pub colors: Vec<u32>,
    #[serde(default)]
    pub background: std::collections::BTreeMap<String, String>,
    #[serde(default)]
    pub icon: String,
    #[serde(default)]
    pub deprecated: bool,
    #[serde(default)]
    pub alternatives: Vec<InstagramTheme>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub(crate) struct InstagramCatalog {
    #[serde(default)]
    pub themes: Vec<InstagramTheme>,
}

/// Instagram's own look: its theme of that name is no theme at all.
fn is_default_theme(theme: &InstagramTheme) -> bool {
    matches!(theme.name.trim().to_lowercase().as_str(), "default" | "classic")
}

fn instagram_look(variant: &InstagramTheme, dark: bool) -> LookRecord {
    let wallpaper = variant
        .background
        .get("2048")
        .or_else(|| variant.background.get("1024"))
        .or_else(|| variant.background.values().next())
        .map(|link| WallpaperRecord::Picture {
            reference: link.clone(),
            color: if dark { 0xFF00_0000 } else { WHITE },
            keep_as: Some(format!("instagram:{}", variant.id)),
        });
    LookRecord { bubbles: (!variant.colors.is_empty()).then(|| bubbles(&variant.colors, dark)), wallpaper }
}

/// An Instagram theme with its light and dark variants. Instagram answers in the light
/// appearance (Messenfeur asks without a dark mode): the theme is the light variant and its
/// alternative the dark one.
fn instagram_theme(theme: &InstagramTheme) -> ThemeRecord {
    let dark = theme.alternatives.first().unwrap_or(theme);
    let light = theme;
    ThemeRecord {
        id: format!("{INSTAGRAM_THEME}{}", theme.id),
        name: theme.name.clone(),
        subtitle: Some(theme.subtitle.clone()).filter(|subtitle| !subtitle.is_empty()),
        origin: ThemeOrigin::Instagram,
        light: instagram_look(light, false),
        dark: instagram_look(dark, true),
        icon: Some(theme.icon.clone()).filter(|icon| !icon.is_empty()),
    }
}

impl InstagramCatalog {
    /// The theme a service id names, by its own id or its variant's. `None` for the default.
    fn find(&self, id: &str) -> Option<&InstagramTheme> {
        self.themes
            .iter()
            .find(|theme| theme.id == id || theme.alternatives.iter().any(|alternative| alternative.id == id))
            .filter(|theme| !is_default_theme(theme))
    }

    fn default_id(&self) -> Option<String> {
        self.themes.iter().find(|theme| is_default_theme(theme)).map(|theme| format!("{INSTAGRAM_THEME}{}", theme.id))
    }

    fn choices(&self) -> Vec<ThemeRecord> {
        self.themes.iter().filter(|theme| !theme.deprecated && !is_default_theme(theme)).map(instagram_theme).collect()
    }
}

/// Rewrites picture references of a look to the core's copies when it keeps them.
fn with_kept_pictures(mut look: LookRecord, kept: &impl Fn(&str) -> bool) -> LookRecord {
    if let Some(WallpaperRecord::Picture { reference, keep_as: Some(keep), .. }) = &mut look.wallpaper {
        if kept(keep) {
            *reference = format!("{WALLPAPER_IMAGE_PREFIX}{keep}");
        }
    }
    look
}

/// Works out a conversation's look in one appearance.
fn resolve(
    look: &ConversationLook,
    instagram: &InstagramCatalog,
    dark: bool,
    kept: &impl Fn(&str) -> bool,
) -> LookRecord {
    let pick = |theme: &ThemeRecord| if dark { theme.dark.clone() } else { theme.light.clone() };
    let theme_look = |id: &str| -> Option<LookRecord> {
        if id == NO_THEME {
            return Some(LookRecord { bubbles: None, wallpaper: None });
        }
        if let Some(name) = id.strip_prefix("messenfeur:") {
            return messenfeur_theme(name).map(|theme| pick(&theme));
        }
        id.strip_prefix(INSTAGRAM_THEME).and_then(|id| instagram.find(id)).map(|theme| pick(&instagram_theme(theme)))
    };
    let local = look.theme.as_deref().and_then(theme_look);
    let shared = look.service_theme.as_deref().and_then(|id| instagram.find(id)).map(|theme| pick(&instagram_theme(theme)));
    let base = local.or(shared).unwrap_or(LookRecord { bubbles: None, wallpaper: None });
    let bubbles = match look.palette.as_deref().and_then(|id| id.strip_prefix("palette:")).and_then(palette) {
        Some(palette) => Some(if dark { palette.dark } else { palette.light }),
        None => base.bubbles,
    };
    let wallpaper = match look.wallpaper.as_deref() {
        Some(NO_WALLPAPER) => None,
        Some(photo) if photo.starts_with("photo:") => {
            Some(WallpaperRecord::Picture { reference: format!("{WALLPAPER_IMAGE_PREFIX}{photo}"), color: 0xFF00_0000, keep_as: None })
        }
        Some(id) => match id.strip_prefix("wallpaper:").and_then(wallpaper_option) {
            Some(option) => if dark { option.dark } else { option.light },
            None => base.wallpaper,
        },
        None => base.wallpaper,
    };
    with_kept_pictures(LookRecord { bubbles, wallpaper }, kept)
}

pub(crate) fn instagram_catalog(json: Option<&str>) -> InstagramCatalog {
    json.and_then(|json| serde_json::from_str(json).ok()).unwrap_or_default()
}

fn catalog(instagram: &InstagramCatalog) -> AppearanceCatalogRecord {
    let mut wallpapers = vec![WallpaperOptionRecord { id: NO_WALLPAPER.into(), name: "None".into(), light: None, dark: None }];
    wallpapers.extend(GRADIENTS.iter().filter_map(|(id, ..)| wallpaper_option(id)));
    wallpapers.extend(PICTURES.iter().filter_map(|(id, ..)| wallpaper_option(id)));
    AppearanceCatalogRecord {
        instagram: instagram.choices(),
        instagram_default: instagram.default_id(),
        themes: THEMES.iter().filter_map(|(id, ..)| messenfeur_theme(id)).collect(),
        palettes: PALETTES.iter().filter_map(|(id, ..)| palette(id)).collect(),
        wallpapers,
    }
}

fn valid_choice(id: Option<&str>, prefixes: &[&str]) -> CoreResult<()> {
    match id {
        Some(id) if !prefixes.iter().any(|prefix| id.starts_with(prefix)) => {
            Err(CoreError::InvalidArgument { detail: format!("appearance choice {id}") })
        }
        _ => Ok(()),
    }
}

impl From<Space> for SpaceRecord {
    fn from(space: Space) -> Self {
        SpaceRecord { id: space.id, name: space.name, symbol: space.symbol, color: space.color, unread: 0 }
    }
}

#[uniffi::export]
impl MessenfeurCore {
    // Appearance

    /// The themes, palettes and wallpapers to choose from.
    pub fn appearance_catalog(&self) -> CoreResult<AppearanceCatalogRecord> {
        let stored = self.store().service_catalog(Service::Instagram.code())?;
        Ok(catalog(&instagram_catalog(stored.as_ref().map(|(json, _)| json.as_str()))))
    }

    /// Loads Instagram's themes again when they are old or missing, with the first Instagram
    /// account. Returns whether the catalog changed. Blocks on the network.
    pub fn refresh_instagram_themes(&self, force: bool) -> CoreResult<bool> {
        let updated = self.store().service_catalog(Service::Instagram.code())?.map(|(_, updated)| updated);
        if !force && updated.is_some_and(|updated| now_ms() - updated < CATALOG_MAX_AGE_MS) {
            return Ok(false);
        }
        let account = self
            .store()
            .accounts()?
            .into_iter()
            .find(|account| account.service == Service::Instagram && account.state == messenfeur_model::AccountState::Active)
            .ok_or_else(|| CoreError::NotFound { detail: "Instagram account".into() })?;
        let catalog: InstagramCatalog = self
            .instagram_client(&account.id.to_string())?
            .call("themes.catalog", &serde_json::json!({}))
            .map_err(crate::instagram::instagram_error)?;
        let json = serde_json::to_string(&catalog).map_err(|error| CoreError::Service { detail: error.to_string() })?;
        self.store().set_service_catalog(Service::Instagram.code(), &json, now_ms())?;
        Ok(true)
    }

    /// How a conversation looks.
    pub fn conversation_appearance(&self, reference: ConversationRef) -> CoreResult<ConversationAppearanceRecord> {
        let key = conversation_key(&reference)?;
        let store = self.store();
        let look = store.look(&key)?;
        let instagram = instagram_catalog(store.service_catalog(Service::Instagram.code())?.as_ref().map(|(json, _)| json.as_str()));
        let kept = |id: &str| store.has_wallpaper_image(id).unwrap_or(false);
        Ok(ConversationAppearanceRecord {
            theme: look.theme.clone(),
            palette: look.palette.clone(),
            wallpaper: look.wallpaper.clone(),
            shared_theme: look
                .service_theme
                .as_deref()
                .and_then(|id| instagram.find(id))
                .map(|theme| format!("{INSTAGRAM_THEME}{}", theme.id))
                .or_else(|| look.service_theme.clone().filter(|_| instagram.themes.is_empty()).map(|id| format!("{INSTAGRAM_THEME}{id}"))),
            can_share: key.service() == Service::Instagram,
            dim: look.dim,
            light: resolve(&look, &instagram, false, &kept),
            dark: resolve(&look, &instagram, true, &kept),
        })
    }

    /// Stores this device's choices for a conversation: a theme (`messenfeur:…` or
    /// `instagram:…`), a palette (`palette:…`) and a wallpaper (`wallpaper:…` or `photo:…`).
    /// `None` leaves a part to the theme. Nothing reaches the service.
    pub fn set_conversation_appearance(
        &self,
        reference: ConversationRef,
        theme: Option<String>,
        palette: Option<String>,
        wallpaper: Option<String>,
    ) -> CoreResult<()> {
        valid_choice(theme.as_deref(), &["messenfeur:", INSTAGRAM_THEME])?;
        valid_choice(palette.as_deref(), &["palette:"])?;
        valid_choice(wallpaper.as_deref(), &["wallpaper:", "photo:"])?;
        let key = conversation_key(&reference)?;
        self.store().set_local_look(&key, theme.as_deref(), palette.as_deref(), wallpaper.as_deref())?;
        self.notify(&[CoreChange::Appearance { reference }]);
        Ok(())
    }

    /// Dims the conversation's wallpaper behind the messages, or shows it as it is.
    pub fn set_wallpaper_dim(&self, reference: ConversationRef, dim: bool) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        self.store().set_look_dim(&key, dim)?;
        self.notify(&[CoreChange::Appearance { reference }]);
        Ok(())
    }

    /// Keeps one of the person's photos as a wallpaper, encrypted in the database. Returns its
    /// wallpaper id (`photo:…`) for [`Self::set_conversation_appearance`].
    pub fn add_wallpaper_photo(&self, data: Vec<u8>, mime_type: String) -> CoreResult<String> {
        if data.is_empty() {
            return Err(CoreError::InvalidArgument { detail: "empty photo".into() });
        }
        let id = format!("photo:{}", uuid::Uuid::new_v4().simple());
        self.store().put_wallpaper_image(&id, &mime_type, &data, now_ms())?;
        Ok(id)
    }

    /// Keeps a downloaded theme background (a picture's `keep_as`), so it shows offline and
    /// after its link expires.
    pub fn keep_wallpaper_image(&self, id: String, data: Vec<u8>, mime_type: String) -> CoreResult<()> {
        if !id.starts_with(INSTAGRAM_THEME) || data.is_empty() {
            return Err(CoreError::InvalidArgument { detail: format!("wallpaper image {id}") });
        }
        self.store().put_wallpaper_image(&id, &mime_type, &data, now_ms())?;
        Ok(())
    }

    /// Sets the theme everyone in an Instagram conversation sees (`instagram:<id>`). Blocks on
    /// the network.
    pub fn set_shared_theme(&self, reference: ConversationRef, theme: String) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        if key.service() != Service::Instagram {
            return Err(CoreError::InvalidArgument { detail: "only Instagram shares themes".into() });
        }
        let id = theme
            .strip_prefix(INSTAGRAM_THEME)
            .ok_or_else(|| CoreError::InvalidArgument { detail: format!("theme {theme}") })?
            .to_owned();
        self.instagram_client(&reference.account_id)?
            .call::<serde_json::Value>("thread.set_theme", &serde_json::json!({ "thread": key.remote_id, "theme": id }))
            .map_err(crate::instagram::instagram_error)?;
        self.store().set_service_theme(&key, Some(&id), now_ms())?;
        self.notify(&[CoreChange::Appearance { reference }]);
        Ok(())
    }

    /// Asks the service for a conversation's shared theme when it was not read for a while:
    /// called when the conversation is opened. The answer comes later as a change.
    pub fn refresh_shared_theme(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        if key.service() != Service::Instagram {
            return Ok(());
        }
        {
            let store = self.store();
            if now_ms() - store.look(&key)?.service_checked_ms < SHARED_THEME_MAX_AGE_MS {
                return Ok(());
            }
            store.mark_service_theme_checked(&key, now_ms())?;
        }
        if let Ok(client) = self.instagram_client(&reference.account_id) {
            let _ = client.call::<serde_json::Value>("thread.theme", &serde_json::json!({ "thread": key.remote_id }));
        }
        Ok(())
    }

    // Spaces

    pub fn spaces(&self) -> CoreResult<Vec<SpaceRecord>> {
        let store = self.store();
        let unread = store.space_unread()?;
        Ok(store
            .spaces()?
            .into_iter()
            .map(|space| {
                let count = unread.get(&space.id).copied().unwrap_or_default();
                SpaceRecord { unread: count, ..space.into() }
            })
            .collect())
    }

    /// Creates a space, or updates it when `id` names one.
    pub fn save_space(&self, id: Option<String>, name: String, symbol: String, color: u32) -> CoreResult<SpaceRecord> {
        let space = Space {
            id: id.unwrap_or_else(|| uuid::Uuid::new_v4().simple().to_string()),
            name: name.trim().to_owned(),
            symbol,
            color,
        };
        self.store().upsert_space(&space).map_err(|error| CoreError::InvalidArgument { detail: error.to_string() })?;
        self.notify(&[CoreChange::Spaces]);
        Ok(space.into())
    }

    /// Deletes a space. Its conversations stay in the inbox.
    pub fn delete_space(&self, id: String) -> CoreResult<()> {
        self.store().delete_space(&id)?;
        self.notify(&[CoreChange::Spaces, CoreChange::Inbox]);
        Ok(())
    }

    pub fn order_spaces(&self, ids: Vec<String>) -> CoreResult<()> {
        self.store().order_spaces(&ids)?;
        self.notify(&[CoreChange::Spaces]);
        Ok(())
    }

    /// Moves a conversation into a space, or out of its space with `None`.
    pub fn set_conversation_space(&self, reference: ConversationRef, space: Option<String>) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        self.store().set_conversation_space(&key, space.as_deref())?;
        self.notify(&[CoreChange::Inbox, CoreChange::Spaces]);
        Ok(())
    }

    /// The inbox of one space, or of every conversation with `None`.
    pub fn space_inbox(
        &self,
        filter: crate::InboxFilterRecord,
        query: Option<String>,
        archived: bool,
        space: Option<String>,
    ) -> CoreResult<Vec<crate::ConversationSummaryRecord>> {
        let store = self.store();
        let summaries = match space {
            Some(space) => store.space_inbox(filter.into(), query.as_deref(), archived, &space)?,
            None => store.inbox(filter.into(), query.as_deref(), archived)?,
        };
        Ok(summaries.into_iter().map(Into::into).collect())
    }
}

impl MessenfeurCore {
    /// Loads a wallpaper picture kept by the core.
    pub(crate) fn load_wallpaper_image(&self, reference: &str) -> CoreResult<Vec<u8>> {
        let id = reference.strip_prefix(WALLPAPER_IMAGE_PREFIX).unwrap_or(reference);
        self.store().wallpaper_image(id)?.ok_or_else(|| CoreError::NotFound { detail: "wallpaper".into() })
    }

    /// Applies the shared theme Instagram reported for a conversation.
    pub(crate) fn apply_shared_theme(&self, key: &messenfeur_model::ConversationKey, theme: &str) -> CoreResult<Vec<CoreChange>> {
        let theme = Some(theme).filter(|theme| !theme.is_empty() && *theme != "0");
        if self.store().set_service_theme(key, theme, now_ms())? {
            return Ok(vec![CoreChange::Appearance { reference: key.into() }]);
        }
        Ok(Vec::new())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sea() -> InstagramTheme {
        InstagramTheme {
            id: "1000000000000001".into(),
            name: "Night Sea".into(),
            colors: vec![0xFF1A_2B3C],
            background: [("2048".to_owned(), "https://cdn.example.invalid/sea-dark.jpg".to_owned())].into(),
            alternatives: vec![InstagramTheme {
                id: "1000000000000002".into(),
                name: "Night Sea".into(),
                colors: vec![0xFFE0_E8F0],
                background: [("1024".to_owned(), "https://cdn.example.invalid/sea-light.jpg".to_owned())].into(),
                deprecated: true,
                ..Default::default()
            }],
            ..Default::default()
        }
    }

    fn catalog_with_sea() -> InstagramCatalog {
        InstagramCatalog {
            themes: vec![sea(), InstagramTheme { id: "1000000000000009".into(), name: "Default".into(), colors: vec![0xFF80_40FF], ..Default::default() }],
        }
    }

    #[test]
    fn instagram_variants_follow_the_appearance() {
        let theme = instagram_theme(&sea());
        assert_eq!(theme.id, "instagram:1000000000000001");
        assert_eq!(theme.light.bubbles.as_ref().unwrap().outgoing, vec![0xFF1A_2B3C]);
        assert_eq!(theme.dark.bubbles.as_ref().unwrap().outgoing, vec![0xFFE0_E8F0]);
        assert_eq!(theme.light.bubbles.as_ref().unwrap().outgoing_text, WHITE);
        assert_eq!(theme.dark.bubbles.as_ref().unwrap().outgoing_text, INK);
        match &theme.dark.wallpaper {
            Some(WallpaperRecord::Picture { reference, keep_as, .. }) => {
                assert_eq!(reference, "https://cdn.example.invalid/sea-light.jpg");
                assert_eq!(keep_as.as_deref(), Some("instagram:1000000000000002"));
            }
            other => panic!("unexpected wallpaper {other:?}"),
        }
    }

    #[test]
    fn default_theme_is_no_theme() {
        let catalog = catalog_with_sea();
        assert!(catalog.find("1000000000000009").is_none());
        assert!(catalog.find("1000000000000002").is_some(), "a variant's id names its theme");
        assert_eq!(catalog.choices().len(), 1);
        assert_eq!(catalog.default_id().as_deref(), Some("instagram:1000000000000009"));
    }

    #[test]
    fn local_choices_override_the_shared_theme_part_by_part() {
        let catalog = catalog_with_sea();
        let none = |_: &str| false;
        let shared = ConversationLook { service_theme: Some("1000000000000001".into()), ..Default::default() };
        let look = resolve(&shared, &catalog, false, &none);
        assert_eq!(look.bubbles.unwrap().outgoing, vec![0xFF1A_2B3C]);
        assert!(matches!(look.wallpaper, Some(WallpaperRecord::Picture { .. })));

        let palette_only = ConversationLook { palette: Some("palette:lime".into()), ..shared.clone() };
        let look = resolve(&palette_only, &catalog, true, &none);
        assert_eq!(look.bubbles.as_ref().unwrap().outgoing[0], 0xFFD6_FF3D);
        assert_eq!(look.bubbles.unwrap().outgoing_text, INK, "dark text on lime");
        assert!(matches!(look.wallpaper, Some(WallpaperRecord::Picture { .. })), "the shared wallpaper stays");

        let plain = ConversationLook { theme: Some(NO_THEME.into()), ..shared.clone() };
        assert_eq!(resolve(&plain, &catalog, true, &none), LookRecord { bubbles: None, wallpaper: None }, "None hides the shared theme");

        let no_wallpaper = ConversationLook { wallpaper: Some(NO_WALLPAPER.into()), ..shared.clone() };
        assert!(resolve(&no_wallpaper, &catalog, false, &none).wallpaper.is_none());

        let local_theme = ConversationLook { theme: Some("messenfeur:dawn".into()), ..shared };
        let look = resolve(&local_theme, &catalog, false, &none);
        assert!(matches!(look.wallpaper, Some(WallpaperRecord::Gradient { .. })));
        assert_eq!(look.bubbles.unwrap().outgoing[0], 0xFFE8_5C24);

        assert_eq!(resolve(&ConversationLook::default(), &catalog, true, &none), LookRecord { bubbles: None, wallpaper: None });
    }

    #[test]
    fn kept_backgrounds_replace_their_links() {
        let catalog = catalog_with_sea();
        let shared = ConversationLook { service_theme: Some("1000000000000001".into()), ..Default::default() };
        let kept = |id: &str| id == "instagram:1000000000000001";
        match resolve(&shared, &catalog, false, &kept).wallpaper {
            Some(WallpaperRecord::Picture { reference, .. }) => assert_eq!(reference, "wallpaper-image:instagram:1000000000000001"),
            other => panic!("unexpected wallpaper {other:?}"),
        }
    }

    #[test]
    fn catalogs_are_complete() {
        let catalog = catalog(&InstagramCatalog::default());
        assert_eq!(catalog.themes.len(), THEMES.len(), "every theme names a palette and a wallpaper that exist");
        assert_eq!(catalog.palettes.len(), PALETTES.len());
        assert_eq!(catalog.wallpapers.len(), 1 + GRADIENTS.len() + PICTURES.len());
        for palette in &catalog.palettes {
            for colors in [&palette.light, &palette.dark] {
                let contrast = |a: u32, b: u32| {
                    let (a, b) = (luminance(a), luminance(b));
                    (a.max(b) + 0.05) / (a.min(b) + 0.05)
                };
                let worst = colors.outgoing.iter().map(|bubble| contrast(*bubble, colors.outgoing_text)).fold(f64::MAX, f64::min);
                assert!(worst >= 3.0, "{} text contrast {worst}", palette.id);
            }
        }
    }
}
