//! Just enough JSON to read Minecraft's own data files.
use std::collections::BTreeMap;

#[derive(Debug, Clone)]
pub enum Json {
    Null,
    Bool,
    Num(f64),
    Str(String),
    List(Vec<Json>),
    Map(BTreeMap<String, Json>),
}

impl Json {
    pub fn parse(text: &str) -> Json {
        let mut p = Parser { s: text.as_bytes(), i: 0 };
        let v = p.value();
        p.space();
        assert_eq!(p.i, p.s.len(), "text after the JSON value");
        v
    }
    pub fn find(&self, key: &str) -> Option<&Json> {
        match self {
            Json::Map(m) => m.get(key),
            _ => None,
        }
    }
    pub fn either(&self, key: &str, other: &str) -> &Json {
        self.find(key).unwrap_or_else(|| self.get(other))
    }
    pub fn get(&self, key: &str) -> &Json {
        self.find(key).unwrap_or_else(|| panic!("no {key:?} in {self:?}"))
    }
    pub fn num(&self) -> f64 {
        match self {
            Json::Num(n) => *n,
            _ => panic!("not a number: {self:?}"),
        }
    }
    pub fn str(&self) -> &str {
        match self {
            Json::Str(s) => s.strip_prefix("minecraft:").unwrap_or(s),
            _ => panic!("not a string: {self:?}"),
        }
    }
    pub fn list(&self) -> &[Json] {
        match self {
            Json::List(l) => l,
            _ => panic!("not a list: {self:?}"),
        }
    }
}

struct Parser<'a> {
    s: &'a [u8],
    i: usize,
}

impl Parser<'_> {
    fn space(&mut self) {
        while self.s.get(self.i).is_some_and(|c| c.is_ascii_whitespace()) {
            self.i += 1;
        }
    }
    fn eat(&mut self, c: u8) -> bool {
        self.space();
        let hit = self.s.get(self.i) == Some(&c);
        self.i += hit as usize;
        hit
    }
    fn word(&mut self, w: &str, v: Json) -> Json {
        assert!(self.s[self.i..].starts_with(w.as_bytes()), "bad JSON at {}", self.i);
        self.i += w.len();
        v
    }
    fn value(&mut self) -> Json {
        self.space();
        match self.s[self.i] {
            b'{' => {
                self.i += 1;
                let mut m = BTreeMap::new();
                while !self.eat(b'}') {
                    self.space();
                    let k = self.string();
                    assert!(self.eat(b':'), "missing colon");
                    m.insert(k, self.value());
                    self.eat(b',');
                }
                Json::Map(m)
            }
            b'[' => {
                self.i += 1;
                let mut l = Vec::new();
                while !self.eat(b']') {
                    l.push(self.value());
                    self.eat(b',');
                }
                Json::List(l)
            }
            b'"' => Json::Str(self.string()),
            b't' => self.word("true", Json::Bool),
            b'f' => self.word("false", Json::Bool),
            b'n' => self.word("null", Json::Null),
            _ => {
                let from = self.i;
                while self.s.get(self.i).is_some_and(|c| b"+-.eE0123456789".contains(c)) {
                    self.i += 1;
                }
                Json::Num(std::str::from_utf8(&self.s[from..self.i]).unwrap().parse().expect("number"))
            }
        }
    }
    fn string(&mut self) -> String {
        assert_eq!(self.s[self.i], b'"');
        let from = self.i + 1;
        self.i = from;
        while self.s[self.i] != b'"' {
            assert_ne!(self.s[self.i], b'\\', "escapes are not used in worldgen files");
            self.i += 1;
        }
        self.i += 1;
        String::from_utf8(self.s[from..self.i - 1].to_vec()).unwrap()
    }
}
