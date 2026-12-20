//! Тегалка PikmiGram: разбор команды, случайный порядок, пачки, упоминания и паузы.
//! Сеть и интерфейс остаются на стороне Java, сюда и обратно передаётся JSON.

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::{Deserialize, Serialize};

pub const DEF_PER: usize = 5;
pub const MAX_PER: usize = 50;
pub const DEF_MIN_MS: u64 = 1500;
pub const DEF_MAX_MS: u64 = 4000;
/// Меньше пауза не бывает.
pub const FLOOR_MS: u64 = 300;
/// Больше 10 минут не имеет смысла.
pub const CEIL_MS: u64 = 600_000;
pub const MAX_HEADER: usize = 500;

/// Настройки одного запуска. Ноль означает «взять из настроек чата».
#[derive(Debug, Default, PartialEq, Serialize)]
pub struct Args {
    pub per: usize,
    pub min_ms: u64,
    pub max_ms: u64,
    pub header: String,
}

/// «3», «2-6», «1,5-4,5» (секунды) в диапазон миллисекунд.
pub fn parse_delay(s: &str) -> Result<(u64, u64), String> {
    let bad = || {
        format!(
            "пауза: секунды от {:.1} до {}, одним числом или диапазоном, например 2-6",
            FLOOR_MS as f64 / 1000.0,
            CEIL_MS / 1000
        )
    };
    let s = s.trim().replace(',', ".");
    let (a, b) = s.split_once('-').unwrap_or((&s, &s));
    let x: f64 = a.trim().parse().map_err(|_| bad())?;
    let y: f64 = b.trim().parse().map_err(|_| bad())?;
    let (x, y) = (x * 1000.0, y * 1000.0);
    // сравнения через contains отсекают и NaN, и бесконечность
    let range = FLOOR_MS as f64..=CEIL_MS as f64;
    if !range.contains(&x) || !range.contains(&y) || y < x {
        return Err(bad());
    }
    Ok((x.round() as u64, y.round() as u64))
}

fn split_word(s: &str) -> (&str, &str) {
    match s.find(char::is_whitespace) {
        Some(i) => (&s[..i], s[i..].trim_start()),
        None => (s, ""),
    }
}

/// «-n 5» или «-n5». None, если слово не этот флаг.
fn take_flag<'a>(word: &'a str, tail: &'a str, name: &str) -> Option<(&'a str, &'a str)> {
    let prefix = word.get(..name.len())?;
    if !prefix.eq_ignore_ascii_case(name) {
        return None;
    }
    let value = &word[name.len()..];
    Some(if value.is_empty() { split_word(tail) } else { (value, tail) })
}

/// Разбирает параметры вида [-n N] [-d МИН-МАКС] [текст]; так экран настроек проверяет ввод.
pub fn parse_args(body: &str) -> Result<Args, String> {
    let mut args = Args::default();
    let mut rest = body.trim();
    while !rest.is_empty() {
        let (word, tail) = split_word(rest);
        if let Some((value, next)) = take_flag(word, tail, "-n") {
            args.per = value
                .parse()
                .ok()
                .filter(|n| (1..=MAX_PER).contains(n))
                .ok_or_else(|| format!("-n: число людей в сообщении от 1 до {MAX_PER}, например -n 3"))?;
            rest = next;
        } else if let Some((value, next)) = take_flag(word, tail, "-d") {
            (args.min_ms, args.max_ms) = parse_delay(value).map_err(|e| format!("-d: {e}"))?;
            rest = next;
        } else {
            break;
        }
    }
    args.header = rest.trim().to_string();
    let length = args.header.chars().count();
    if length > MAX_HEADER {
        return Err(format!(
            "текст в начале сообщения слишком длинный ({length} из {MAX_HEADER} символов)"
        ));
    }
    Ok(args)
}

#[derive(Debug, Clone, Deserialize)]
pub struct Member {
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub name: String,
}

#[derive(Debug, Deserialize)]
pub struct PlanRequest {
    pub members: Vec<Member>,
    #[serde(default)]
    pub per: usize,
    #[serde(default)]
    pub min_ms: u64,
    #[serde(default)]
    pub max_ms: u64,
    #[serde(default)]
    pub header: String,
}

/// Упоминание по id для человека без @username. Смещения в UTF-16, как требует Telegram.
#[derive(Debug, Serialize)]
pub struct Mention {
    pub offset: usize,
    pub length: usize,
    pub member: usize,
}

#[derive(Debug, Serialize)]
pub struct Message {
    pub text: String,
    pub mentions: Vec<Mention>,
    pub people: usize,
    /// Пауза после этого сообщения.
    pub delay_ms: u64,
}

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// Делит участников на сообщения в новом случайном порядке.
pub fn plan(request: &PlanRequest, rng: &mut fastrand::Rng) -> Vec<Message> {
    let per = if (1..=MAX_PER).contains(&request.per) { request.per } else { DEF_PER };
    let (mut lo, mut hi) = (request.min_ms, request.max_ms);
    if lo < FLOOR_MS || hi < lo || hi > CEIL_MS {
        (lo, hi) = (DEF_MIN_MS, DEF_MAX_MS);
    }

    let mut order: Vec<usize> = (0..request.members.len()).collect();
    rng.shuffle(&mut order);

    order
        .chunks(per)
        .map(|chunk| {
            let mut text = String::new();
            let mut mentions = Vec::new();
            if !request.header.is_empty() {
                text.push_str(&request.header);
                text.push('\n');
            }
            for (i, &index) in chunk.iter().enumerate() {
                if i > 0 {
                    text.push(' ');
                }
                let member = &request.members[index];
                if !member.username.is_empty() {
                    text.push('@');
                    text.push_str(&member.username);
                    continue;
                }
                let name = match member.name.trim() {
                    "" => "участник",
                    name => name,
                };
                let name: String = name.chars().take(64).collect();
                mentions.push(Mention { offset: utf16_len(&text), length: utf16_len(&name), member: index });
                text.push_str(&name);
            }
            Message { text, mentions, people: chunk.len(), delay_ms: rng.u64(lo..=hi) }
        })
        .collect()
}

fn parse_json(body: &str) -> String {
    match parse_args(body) {
        Ok(args) => serde_json::json!({ "args": args }).to_string(),
        Err(error) => serde_json::json!({ "error": error }).to_string(),
    }
}

fn plan_json(input: &str) -> String {
    match serde_json::from_str::<PlanRequest>(input) {
        Ok(request) => {
            serde_json::json!({ "messages": plan(&request, &mut fastrand::Rng::new()) }).to_string()
        }
        Err(error) => serde_json::json!({ "error": error.to_string() }).to_string(),
    }
}

/// Паника не должна пересекать границу JNI, иначе упадёт всё приложение.
fn call(mut env: JNIEnv, input: JString, f: fn(&str) -> String) -> jstring {
    let input: String = match env.get_string(&input) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let output = std::panic::catch_unwind(|| f(&input))
        .unwrap_or_else(|_| r#"{"error":"внутренняя ошибка тегалки"}"#.to_string());
    env.new_string(output).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_PikmiTagNative_parse(
    env: JNIEnv,
    _class: JClass,
    body: JString,
) -> jstring {
    call(env, body, parse_json)
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_PikmiTagNative_plan(
    env: JNIEnv,
    _class: JClass,
    request: JString,
) -> jstring {
    call(env, request, plan_json)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn member(username: &str, name: &str) -> Member {
        Member { username: username.into(), name: name.into() }
    }

    #[test]
    fn parses_flags_and_header() {
        let args = parse_args("-n 3 -d 2-6 Все сюда").unwrap();
        assert_eq!(args, Args { per: 3, min_ms: 2000, max_ms: 6000, header: "Все сюда".into() });
        let args = parse_args("-n7 -d1,5").unwrap();
        assert_eq!((args.per, args.min_ms, args.max_ms), (7, 1500, 1500));
        assert_eq!(parse_args("").unwrap(), Args::default());
        assert_eq!(parse_args("привет -n 3").unwrap().header, "привет -n 3");
        assert_eq!(parse_args("я").unwrap().header, "я");
    }

    #[test]
    fn rejects_bad_values() {
        for body in ["-n 0", "-n 51", "-n", "-d 0.1", "-d 6-2", "-d 700", "-d nan", "-d inf", "-d x"] {
            assert!(parse_args(body).is_err(), "{body}");
        }
        assert!(parse_args(&"а".repeat(MAX_HEADER + 1)).is_err());
    }

    #[test]
    fn tags_everyone_once_within_limits() {
        let request = PlanRequest {
            members: (0..23).map(|i| member(&format!("user{i}"), "")).collect(),
            per: 5,
            min_ms: 2000,
            max_ms: 3000,
            header: String::new(),
        };
        let messages = plan(&request, &mut fastrand::Rng::with_seed(1));
        assert_eq!(messages.iter().map(|m| m.people).collect::<Vec<_>>(), [5, 5, 5, 5, 3]);
        assert!(messages.iter().all(|m| (2000..=3000).contains(&m.delay_ms)));
        let mut tags: Vec<&str> = messages.iter().flat_map(|m| m.text.split(' ')).collect();
        tags.sort();
        tags.dedup();
        assert_eq!(tags.len(), 23);
    }

    #[test]
    fn mention_offsets_are_utf16() {
        let request = PlanRequest {
            members: vec![member("", "Аня 🌸")],
            per: 1,
            min_ms: 0,
            max_ms: 0,
            header: "🔥 сюда".into(),
        };
        let message = &plan(&request, &mut fastrand::Rng::with_seed(1))[0];
        let units: Vec<u16> = message.text.encode_utf16().collect();
        let m = &message.mentions[0];
        assert_eq!(String::from_utf16(&units[m.offset..m.offset + m.length]).unwrap(), "Аня 🌸");
        assert!((DEF_MIN_MS..=DEF_MAX_MS).contains(&message.delay_ms));
    }
}
