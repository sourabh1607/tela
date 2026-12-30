//! Sanity-check the bundled seed lists against known ad/tracker URLs.
//! Run: cargo run --release --example check_lists -- ../../app/src/main/assets/filters

use std::fs;
use std::path::Path;
use std::time::Instant;

use tela_adblock::{cosmetic_packed, engine_from_rules, should_block};

fn main() {
    let dir = std::env::args()
        .nth(1)
        .expect("usage: check_lists <filters-dir>");
    let mut rules = String::new();
    for entry in fs::read_dir(Path::new(&dir)).expect("read filters dir") {
        let path = entry.expect("entry").path();
        if path.extension().is_some_and(|ext| ext == "txt") {
            rules.push_str(&fs::read_to_string(&path).expect("read list"));
            rules.push('\n');
        }
    }
    let started = Instant::now();
    let engine = engine_from_rules(&rules);
    println!(
        "compiled {} bytes of rules in {:?}",
        rules.len(),
        started.elapsed()
    );
    println!("serialized engine: {} bytes", engine.serialize().len());

    let blocked = [
        ("https://googleads.g.doubleclick.net/pagead/id", "script"),
        ("https://www.google-analytics.com/analytics.js", "script"),
        ("https://connect.facebook.net/en_US/fbevents.js", "script"),
        ("https://securepubads.g.doubleclick.net/tag/js/gpt.js", "script"),
        ("https://ads.yahoo.com/st?_p=abc", "image"),
    ];
    let allowed = [
        ("https://www.youtube.com/watch?v=abc", "document"),
        ("https://cdn.example.com/video/master.m3u8", "xmlhttprequest"),
        ("https://en.wikipedia.org/wiki/Television", "document"),
        ("https://www.google.com/search?q=tv", "document"),
    ];
    let mut failures = 0;
    for (url, kind) in blocked {
        let result = should_block(&engine, url, "https://news.example.com/article", kind);
        println!("{} block  {url}", if result { "OK " } else { "FAIL" });
        if !result {
            failures += 1;
        }
    }
    for (url, kind) in allowed {
        let result = should_block(&engine, url, "https://example.com/", kind);
        println!("{} allow  {url}", if !result { "OK " } else { "FAIL" });
        if result {
            failures += 1;
        }
    }
    let cosmetic = cosmetic_packed(&engine, "https://www.bbc.com/news");
    println!("cosmetic payload for bbc.com: {} bytes", cosmetic.len());
    if failures > 0 {
        std::process::exit(1);
    }
    println!("all checks passed");
}
