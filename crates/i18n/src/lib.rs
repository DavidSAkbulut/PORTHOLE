//! A process-wide language switch for user-visible text.
//!
//! English is the default; Turkish is the second language. Text is written in
//! place as `tr!("English {x}", "Türkçe {x}")`, which picks the active
//! language at run time and returns a `String`.

use std::sync::atomic::{AtomicU8, Ordering};

/// The languages PORTHOLE speaks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Language {
    En,
    Tr,
}

impl Language {
    /// Parses a BCP 47-ish tag: anything starting with "tr" is Turkish,
    /// everything else English.
    pub fn from_tag(tag: &str) -> Self {
        if tag.trim().to_ascii_lowercase().starts_with("tr") {
            Self::Tr
        } else {
            Self::En
        }
    }

    /// The short tag the UI uses: `"en"` or `"tr"`.
    pub fn tag(self) -> &'static str {
        match self {
            Self::En => "en",
            Self::Tr => "tr",
        }
    }
}

const EN: u8 = 0;
const TR: u8 = 1;

static CURRENT: AtomicU8 = AtomicU8::new(EN);

/// Switches the process-wide language (see [`Language::from_tag`]).
pub fn set_language(tag: &str) {
    let value = match Language::from_tag(tag) {
        Language::En => EN,
        Language::Tr => TR,
    };
    CURRENT.store(value, Ordering::Relaxed);
}

/// The active language.
pub fn language() -> Language {
    if CURRENT.load(Ordering::Relaxed) == TR {
        Language::Tr
    } else {
        Language::En
    }
}

/// True while Turkish is active.
pub fn is_tr() -> bool {
    language() == Language::Tr
}

/// Picks one of two fixed strings, for text that needs no formatting.
pub fn pick(en: &'static str, tr: &'static str) -> &'static str {
    if is_tr() { tr } else { en }
}

/// `tr!("English {x}", "Türkçe {x}")` → `String` in the active language.
///
/// Both literals are `format!` strings; inline captures work, and extra
/// positional arguments are passed to whichever literal is chosen (so both
/// must use all of them).
#[macro_export]
macro_rules! tr {
    ($en:literal, $tr:literal $(,)?) => {
        if $crate::is_tr() {
            ::std::format!($tr)
        } else {
            ::std::format!($en)
        }
    };
    ($en:literal, $tr:literal, $($arg:tt)+) => {
        if $crate::is_tr() {
            ::std::format!($tr, $($arg)+)
        } else {
            ::std::format!($en, $($arg)+)
        }
    };
}

#[cfg(test)]
mod tests {
    use super::*;

    // One test: the language is process-wide, so parallel tests would race.
    #[test]
    fn switches_language() {
        assert_eq!(Language::from_tag("tr-TR"), Language::Tr);
        assert_eq!(Language::from_tag("TR"), Language::Tr);
        assert_eq!(Language::from_tag("en-US"), Language::En);
        assert_eq!(Language::from_tag(""), Language::En);

        set_language("en");
        let n = 3;
        assert_eq!(tr!("{n} phones", "{n} telefon"), "3 phones");
        assert_eq!(tr!("{} of {}", "{1} içinde {0}", 1, 2), "1 of 2");
        assert_eq!(pick("Hello", "Merhaba"), "Hello");
        assert_eq!(language().tag(), "en");

        set_language("tr");
        assert!(is_tr());
        assert_eq!(tr!("{n} phones", "{n} telefon"), "3 telefon");
        assert_eq!(tr!("{} of {}", "{1} içinde {0}", 1, 2), "2 içinde 1");
        assert_eq!(pick("Hello", "Merhaba"), "Merhaba");

        set_language("de");
        assert!(!is_tr());
    }
}
