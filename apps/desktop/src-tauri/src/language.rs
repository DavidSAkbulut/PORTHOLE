//! The UI language: English by default, Turkish as the second language. The
//! choice is kept in `language` in the agent's data folder; until one is made
//! the Windows display language decides.

use agent_core::pairing;
use std::path::PathBuf;

const FILE: &str = "language";

fn path() -> PathBuf {
    pairing::data_dir().join(FILE)
}

/// Normalises any tag to the two the app knows.
pub fn normalise(tag: &str) -> &'static str {
    i18n::Language::from_tag(tag).tag()
}

/// The saved choice, if any.
fn stored() -> Option<&'static str> {
    let text = std::fs::read_to_string(path()).ok()?;
    let text = text.trim();
    (!text.is_empty()).then(|| normalise(text))
}

/// Turkish when Windows itself is shown in Turkish, otherwise English.
#[cfg(target_os = "windows")]
fn system_default() -> &'static str {
    #[link(name = "kernel32")]
    unsafe extern "system" {
        fn GetUserDefaultUILanguage() -> u16;
    }
    const LANG_TURKISH: u16 = 0x1F;
    // SAFETY: no arguments, returns a LANGID.
    let langid = unsafe { GetUserDefaultUILanguage() };
    if langid & 0x3FF == LANG_TURKISH {
        "tr"
    } else {
        "en"
    }
}

#[cfg(not(target_os = "windows"))]
fn system_default() -> &'static str {
    let tag = std::env::var("LC_ALL")
        .or_else(|_| std::env::var("LANG"))
        .unwrap_or_default();
    normalise(&tag)
}

/// Applies the saved (or system) language. Call before anything user-visible.
pub fn init() {
    i18n::set_language(stored().unwrap_or_else(system_default));
}

/// Switches the language and remembers it. Returns the tag now in use.
pub fn set(tag: &str) -> Result<&'static str, String> {
    let tag = normalise(tag);
    i18n::set_language(tag);
    let file = path();
    if let Some(dir) = file.parent() {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    std::fs::write(&file, tag).map_err(|e| e.to_string())?;
    Ok(tag)
}

/// The tag in use: `"en"` or `"tr"`.
pub fn current() -> &'static str {
    i18n::language().tag()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tags_are_normalised() {
        assert_eq!(normalise("tr-TR"), "tr");
        assert_eq!(normalise("en-GB"), "en");
        assert_eq!(normalise("de"), "en");
    }
}
