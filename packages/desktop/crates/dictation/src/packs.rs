//! The languages dictation can write and the model files each needs, as published for tinyasr.
use std::collections::BTreeSet;

/// Where the files are, at the revision their sizes and digests below are of.
pub const SOURCE: &str = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models";

/// A model file, published as `<name>.gz`; `bytes` and `sha256` are of that.
#[derive(Debug, PartialEq)]
pub struct File {
    pub name: &'static str,
    pub bytes: u64,
    pub sha256: &'static str,
}

/// Tells speech from silence; every language needs it.
pub const SPEECH: File = File { name: "silero_vad.onnx", bytes: 1_936_861, sha256: "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13" };

/// Tells which language is spoken; needed once there is more than one.
pub const DETECTOR: File = File { name: "tinylid.bin", bytes: 3_877_996, sha256: "40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876" };

/// A recognizer and the languages it writes, one at a time.
#[derive(Debug, PartialEq)]
pub struct Pack {
    pub file: File,
    pub langs: &'static [&'static str],
}

const fn pack(name: &'static str, bytes: u64, sha256: &'static str, langs: &'static [&'static str]) -> Pack {
    Pack { file: File { name, bytes, sha256 }, langs }
}

const PACKS: [Pack; 37] = [
    pack("am.tzf", 36_730_123, "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827", &["am"]),
    pack("ar.tzf", 31_288_180, "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3", &["ar"]),
    pack("be.tzf", 36_771_925, "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744", &["be"]),
    pack("bg-sr-hr-bs-sl-mk.tzf", 36_792_910, "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189", &["bg", "sr", "hr", "bs", "sl", "mk"]),
    pack("bn.tzf", 35_834_382, "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791", &["bn"]),
    pack("el.tzf", 35_845_004, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361", &["el"]),
    pack("en-es-it-pt.tzf", 32_201_841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20", &["en", "es", "it", "pt"]),
    pack("en-fa.tzf", 30_111_631, "026ec5da9f9eede7619f2c18e1fe2766a389dd6368f998572d2edc7cb9e36411", &["en", "fa"]),
    pack("en-km.tzf", 30_127_841, "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590", &["en", "km"]),
    pack("en-ru-uk.tzf", 33_400_935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53", &["en", "ru", "uk"]),
    pack("fr-de.tzf", 32_274_593, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226", &["fr", "de"]),
    pack("gu-bn-pa-si-or-as.tzf", 38_290_793, "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d", &["gu", "pa", "si", "or", "as"]),
    pack("he.tzf", 37_799_563, "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365", &["he"]),
    pack("hi-mr-ur.tzf", 31_845_582, "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed", &["hi", "mr", "ur"]),
    pack("hu-fi-et.tzf", 37_774_766, "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353", &["hu", "fi", "et"]),
    pack("id-ms.tzf", 31_307_736, "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac", &["id", "ms"]),
    pack("ja.tzf", 38_764_152, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7", &["ja"]),
    pack("ka-hy.tzf", 36_813_389, "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b", &["ka", "hy"]),
    pack("kk-ky.tzf", 37_766_858, "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12", &["kk", "ky"]),
    pack("ko.tzf", 37_771_646, "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0", &["ko"]),
    pack("ku.tzf", 36_787_158, "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8", &["ku-Kurmanji", "ku-Sorani"]),
    pack("lt-lv.tzf", 36_807_639, "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991", &["lt", "lv"]),
    pack("mn.tzf", 36_715_471, "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295", &["mn"]),
    pack("my.tzf", 35_838_550, "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce", &["my"]),
    pack("nl-sv-no-da-is-af.tzf", 38_278_216, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234", &["nl", "sv", "no", "da", "is", "af"]),
    pack("pl-cs-sk.tzf", 31_813_763, "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd", &["pl", "cs", "sk"]),
    pack("ro-sq.tzf", 36_809_390, "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91", &["ro", "sq"]),
    pack("ta-te-kn-ml.tzf", 38_749_394, "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853", &["ta", "te", "kn", "ml"]),
    pack("tg.tzf", 36_742_394, "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69", &["tg"]),
    pack("th-lo.tzf", 36_804_870, "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8", &["th", "lo"]),
    pack("tk.tzf", 36_778_359, "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967", &["tk"]),
    pack("tr-az.tzf", 31_313_496, "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78", &["tr", "az"]),
    pack("tt-ba.tzf", 37_754_681, "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052", &["tt", "ba"]),
    pack("uz.tzf", 34_192_838, "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546", &["uz"]),
    pack("vi.tzf", 36_794_068, "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe", &["vi"]),
    pack("yue.tzf", 39_728_127, "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e", &["yue"]),
    pack("zh.tzf", 37_248_428, "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59", &["zh-Hans", "zh-Hant"]),
];

const ENGLISH: &str = "en";

/// Every language by name, with the code its pack knows it by.
pub const LANGS: [(&str, &str); 75] = [
    ("af", "Afrikaans"),
    ("sq", "Albanian"),
    ("am", "Amharic"),
    ("ar", "Arabic"),
    ("hy", "Armenian"),
    ("as", "Assamese"),
    ("az", "Azerbaijani"),
    ("ba", "Bashkir"),
    ("be", "Belarusian"),
    ("bn", "Bengali"),
    ("bs", "Bosnian"),
    ("bg", "Bulgarian"),
    ("my", "Burmese"),
    ("yue", "Cantonese"),
    ("zh-Hans", "Chinese (Simplified)"),
    ("zh-Hant", "Chinese (Traditional)"),
    ("hr", "Croatian"),
    ("cs", "Czech"),
    ("da", "Danish"),
    ("nl", "Dutch"),
    ("en", "English"),
    ("et", "Estonian"),
    ("fi", "Finnish"),
    ("fr", "French"),
    ("ka", "Georgian"),
    ("de", "German"),
    ("el", "Greek"),
    ("gu", "Gujarati"),
    ("he", "Hebrew"),
    ("hi", "Hindi"),
    ("hu", "Hungarian"),
    ("is", "Icelandic"),
    ("id", "Indonesian"),
    ("it", "Italian"),
    ("ja", "Japanese"),
    ("kn", "Kannada"),
    ("kk", "Kazakh"),
    ("km", "Khmer"),
    ("ko", "Korean"),
    ("ku-Kurmanji", "Kurdish (Kurmanji)"),
    ("ku-Sorani", "Kurdish (Sorani)"),
    ("ky", "Kyrgyz"),
    ("lo", "Lao"),
    ("lv", "Latvian"),
    ("lt", "Lithuanian"),
    ("mk", "Macedonian"),
    ("ms", "Malay"),
    ("ml", "Malayalam"),
    ("mr", "Marathi"),
    ("mn", "Mongolian"),
    ("no", "Norwegian"),
    ("or", "Odia"),
    ("fa", "Persian"),
    ("pl", "Polish"),
    ("pt", "Portuguese"),
    ("pa", "Punjabi"),
    ("ro", "Romanian"),
    ("ru", "Russian"),
    ("sr", "Serbian"),
    ("si", "Sinhala"),
    ("sk", "Slovak"),
    ("sl", "Slovenian"),
    ("es", "Spanish"),
    ("sv", "Swedish"),
    ("tg", "Tajik"),
    ("ta", "Tamil"),
    ("tt", "Tatar"),
    ("te", "Telugu"),
    ("th", "Thai"),
    ("tr", "Turkish"),
    ("tk", "Turkmen"),
    ("uk", "Ukrainian"),
    ("ur", "Urdu"),
    ("uz", "Uzbek"),
    ("vi", "Vietnamese"),
];

pub fn name(lang: &str) -> &'static str {
    LANGS.iter().find(|(code, _)| *code == lang).map_or("", |(_, name)| name)
}

/// `lang` as the table spells it, so a code read from a file or a menu lasts; `None` when nothing writes it.
pub fn known(lang: &str) -> Option<&'static str> {
    LANGS.iter().find(|(code, _)| *code == lang).map(|(code, _)| *code)
}

/// The pack that writes each of `langs`: one of those in `have`, else one picked for a language before it, where that has it.
fn packs(langs: &[&str], have: &BTreeSet<&str>) -> Vec<&'static Pack> {
    let mut picked: Vec<&'static Pack> = Vec::new();
    for lang in langs {
        let here = writing(lang).find(|p| have.contains(p.file.name));
        let pack = here.or_else(|| picked.iter().copied().find(|p| p.langs.contains(lang))).or_else(|| writing(lang).next());
        picked.extend(pack);
    }
    picked
}

/// Every pack that writes `lang`, the one to download for it first.
pub fn writing(lang: &str) -> impl Iterator<Item = &'static Pack> {
    PACKS.iter().filter(move |p| p.langs.contains(&lang))
}

/// The files `langs` need where those in `have` are, in the order to get them: the first language's before the rest, so it
/// can be used first.
pub fn files(langs: &[&str], have: &BTreeSet<&str>) -> Vec<&'static File> {
    let packs = packs(langs, have);
    let mut files: Vec<&'static File> = Vec::new();
    for (i, pack) in packs.iter().enumerate() {
        match i {
            0 => files.push(&SPEECH),
            _ if !files.contains(&&DETECTOR) => files.push(&DETECTOR),
            _ => {}
        }
        if !files.contains(&&pack.file) {
            files.push(&pack.file);
        }
    }
    files
}

/// The language a machine whose preferred languages are `tags` (BCP 47, most wanted first) is most likely spoken to in.
/// Many set theirs to English whatever they speak, and English comes along anyway, so another language they list, or
/// their region's, goes before it.
pub fn guess<'a>(tags: impl IntoIterator<Item = &'a str> + Clone) -> &'static str {
    let listed = tags.clone().into_iter().filter_map(tagged).find(|lang| *lang != ENGLISH);
    listed.or_else(|| tags.into_iter().find_map(regional)).unwrap_or(ENGLISH)
}

/// `lang` and English, which talk about code needs whatever language it is in.
pub fn with_english(lang: &'static str) -> Vec<&'static str> {
    if lang == ENGLISH { vec![ENGLISH] } else { vec![lang, ENGLISH] }
}

/// The language a BCP 47 tag names, if anything writes it.
pub fn tagged(tag: &str) -> Option<&'static str> {
    let tag = tag.to_ascii_lowercase().replace('_', "-");
    let mut parts = tag.split('-');
    let base = parts.next()?;
    let rest: Vec<&str> = parts.collect();
    match base {
        "nb" | "nn" => known("no"),
        "ku" | "kmr" => known("ku-Kurmanji"),
        "ckb" => known("ku-Sorani"),
        "zh" if !rest.contains(&"hans") && rest.iter().any(|p| ["hant", "tw", "hk", "mo"].contains(p)) => known("zh-Hant"),
        "zh" => known("zh-Hans"),
        base => known(base),
    }
}

/// The language nearly everyone in `tag`'s region speaks, for regions that have one.
fn regional(tag: &str) -> Option<&'static str> {
    let region = tag.split(['-', '_']).skip(1).find(|part| part.len() == 2)?.to_ascii_uppercase();
    known(match region.as_str() {
        "AR" | "CL" | "CO" | "ES" | "MX" | "PE" => "es",
        "AT" | "DE" => "de",
        "BR" | "PT" => "pt",
        "CN" => "zh-Hans",
        "CZ" => "cs",
        "DK" => "da",
        "EG" | "SA" => "ar",
        "FI" => "fi",
        "FR" => "fr",
        "GR" => "el",
        "HU" => "hu",
        "ID" => "id",
        "IL" => "he",
        "IR" => "fa",
        "IT" => "it",
        "JP" => "ja",
        "KR" => "ko",
        "NL" => "nl",
        "NO" => "no",
        "PL" => "pl",
        "RO" => "ro",
        "RU" => "ru",
        "SE" => "sv",
        "TH" => "th",
        "TR" => "tr",
        "TW" => "zh-Hant",
        "UA" => "uk",
        "VN" => "vi",
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn names(langs: &[&str]) -> Vec<&'static str> {
        files(langs, &BTreeSet::new()).into_iter().map(|f| f.name).collect()
    }

    #[test]
    fn a_machine_is_spoken_to_in_its_first_language_dictation_can_write() {
        assert_eq!(guess(["vi-VN", "en-US"]), "vi");
        assert_eq!(guess(["sw-KE", "fr_FR"]), "fr");
        assert_eq!(guess(["nb-NO"]), "no");
        assert_eq!(guess(["ku-TR"]), "ku-Kurmanji");
        assert_eq!(guess(["ckb-IQ"]), "ku-Sorani");
        assert_eq!(guess(["zh-Hant-TW"]), "zh-Hant");
        assert_eq!(guess(["zh-TW"]), "zh-Hant");
        assert_eq!(guess(["zh-Hans-HK"]), "zh-Hans");
        assert_eq!(guess(["zh_CN"]), "zh-Hans");
        assert_eq!(guess(["tlh"]), "en");
        assert_eq!(guess([]), "en");
    }

    #[test]
    fn a_machine_set_to_english_is_spoken_to_in_the_other_language_it_hints_at() {
        assert_eq!(guess(["en-US", "vi-VN"]), "vi");
        assert_eq!(guess(["en-VN"]), "vi");
        assert_eq!(guess(["en_KR"]), "ko");
        assert_eq!(guess(["en-Latn-JP"]), "ja");
        assert_eq!(guess(["en-US"]), "en");
        assert_eq!(guess(["en-IN"]), "en");
    }

    #[test]
    fn the_first_language_can_be_used_before_english_lands() {
        assert_eq!(names(&with_english("vi")), ["silero_vad.onnx", "vi.tzf", "tinylid.bin", "en-es-it-pt.tzf"]);
        assert_eq!(names(&with_english("en")), ["silero_vad.onnx", "en-es-it-pt.tzf"]);
    }

    #[test]
    fn a_pack_that_already_writes_a_language_saves_another_download() {
        assert_eq!(names(&["ru", "en"]), ["silero_vad.onnx", "en-ru-uk.tzf", "tinylid.bin"]);
        assert_eq!(names(&["en", "es"]), ["silero_vad.onnx", "en-es-it-pt.tzf", "tinylid.bin"]);
    }

    #[test]
    fn every_language_has_a_pack_and_every_pack_only_named_languages() {
        for (lang, name) in LANGS {
            assert_eq!(packs(&[lang], &BTreeSet::new()).len(), 1, "{name} has no pack");
        }
        for lang in PACKS.iter().flat_map(|p| p.langs) {
            assert!(known(lang).is_some(), "{lang} has no name");
        }
        assert!(LANGS.is_sorted_by_key(|(_, name)| *name));
    }
}
