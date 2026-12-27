//! What the wearer says the guesses should have been.
//!
//! Two files beside the database, written by the app: `sleep_labels.json` (this was no sleep; I woke
//! at another time; I slept here too) and `movement.json` (this was a ride; it was nothing; it lasted
//! longer; I ran here and the ring saw none of it). They
//! are applied before anything is worked out, so every number follows. The ring's readings are never
//! touched, and both files keep the guess beside the answer, for tuning the guesses later.
//!
//! Answers are stretches of time and not marks on a "night" or a "walk": the next sync can move a
//! bound a little, or join the sofa to the real night that followed.

use std::collections::BTreeMap;
use std::path::Path;

use serde_json::Value;

/// What is left beside a cut is only a sleep of its own from half an hour up.
const LEAST_SLEEP_S: f64 = 1800.0;
/// A nap somebody remembers can be shorter than one worth guessing.
const LEAST_ADDED_S: f64 = 600.0;
const MOST_SLEEP_S: f64 = 20.0 * 3600.0;
/// A bound found this far from where it was when it was corrected is another sleep's.
const SAME_BOUND_S: f64 = 3.0 * 3600.0;

/// A corrected sleep: where it was found, and the ends that were wrong.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Times {
    pub found: (f64, f64),
    pub start: Option<f64>,
    pub end: Option<f64>,
}

#[derive(Default, Debug)]
pub struct Sleep {
    /// Awake though it looked like sleep, in order.
    pub awake: Vec<(f64, f64)>,
    pub times: Vec<Times>,
    /// Slept though the ring found none, in order.
    pub added: Vec<(f64, f64)>,
}

fn load(db: &Path, name: &str) -> Value {
    std::fs::read_to_string(db.parent().unwrap_or(Path::new(".")).join(name))
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or(Value::Null)
}

/// The sleep the wearer says they need, in seconds: `sleep_need.json`, `{"hours": 7}`. Without the
/// file it is worked out. What nobody can mean is as good as nothing.
pub fn read_sleep_need(db: &Path) -> Option<i32> {
    let hours = load(db, "sleep_need.json")["hours"].as_f64()?;
    (4.0..=12.0).contains(&hours).then(|| (hours * 3600.0).round() as i32)
}

fn stretch(v: &Value) -> Option<(f64, f64)> {
    let (a, b) = (v["from_unix"].as_f64()?, v["to_unix"].as_f64()?);
    (b > a && b - a <= 86_400.0).then_some((a, b))
}

/// A file that is not there or cannot be read says nothing.
pub fn read_sleep(db: &Path) -> Sleep {
    let v = load(db, "sleep_labels.json");
    let list = |key: &str| v[key].as_array().cloned().unwrap_or_default();
    let mut awake: Vec<(f64, f64)> = list("labels").iter().filter_map(stretch).collect();
    awake.sort_by(|a, b| a.0.total_cmp(&b.0));
    let mut added: Vec<(f64, f64)> =
        list("added").iter().filter_map(stretch).filter(|(a, b)| (LEAST_ADDED_S..=MOST_SLEEP_S).contains(&(b - a))).collect();
    added.sort_by(|a, b| a.0.total_cmp(&b.0));
    let times = list("times")
        .iter()
        .filter_map(|t| Some(Times { found: stretch(t)?, start: t["start_unix"].as_f64(), end: t["end_unix"].as_f64() }))
        .collect();
    Sleep { awake, times, added }
}

impl Sleep {
    /// The sleeps that `from..to` really was; `None` when nothing was said about it.
    pub fn of(&self, from: f64, to: f64) -> Option<Vec<(f64, f64)>> {
        let moved = self.moved(from, to);
        let (start, end) = moved.unwrap_or((from, to));
        cut(start, end, &self.awake).or(moved.map(|m| vec![m]))
    }

    fn moved(&self, from: f64, to: f64) -> Option<(f64, f64)> {
        let near = |a: f64, b: f64| (a - b).abs() <= SAME_BOUND_S;
        let t = self.times.iter().rev().find(|t| {
            let (a, b) = t.found;
            (b.min(to) - a.max(from)) * 2.0 >= b - a
        })?;
        let start = t.start.filter(|_| near(from, t.found.0)).unwrap_or(from);
        let end = t.end.filter(|_| near(to, t.found.1)).unwrap_or(to);
        ((start, end) != (from, to) && (LEAST_SLEEP_S..=MOST_SLEEP_S).contains(&(end - start))).then_some((start, end))
    }
}

fn cut(from: f64, to: f64, awake: &[(f64, f64)]) -> Option<Vec<(f64, f64)>> {
    let mut touched = false;
    let mut left = Vec::new();
    let mut at = from;
    for &(a, b) in awake.iter().filter(|(a, b)| *a < to && *b > from) {
        touched = true;
        if a > at {
            left.push((at, a));
        }
        at = at.max(b);
    }
    if at < to {
        left.push((at, to));
    }
    touched.then(|| left.into_iter().filter(|(a, b)| b - a >= LEAST_SLEEP_S).collect())
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Said {
    /// The hands moved, not the wearer.
    Nothing,
    /// No steps in it.
    Ride,
    Run,
    Other,
}

impl Said {
    /// What a minute costs when the ring saw nothing of it: the low end of the usual tables.
    fn usual_met(self) -> f64 {
        match self {
            Said::Nothing => 1.0,
            Said::Ride => 5.0,
            Said::Run => 8.0,
            Said::Other => 3.5,
        }
    }
}

/// What was said about movement, by minute since 1970 on the wearer's clock.
#[derive(Default)]
pub struct Moves(BTreeMap<i64, (Said, Option<f64>)>, BTreeMap<i64, usize>);

pub fn read_moves(db: &Path) -> Moves {
    let mut out = BTreeMap::new();
    let mut stretches = BTreeMap::new();
    for (i, l) in load(db, "movement.json")["labels"].as_array().into_iter().flatten().enumerate() {
        let Some((found, minutes)) = local_minute(l).zip(l["minutes"].as_i64()) else { continue };
        let said_minutes = l["said_minutes"].as_i64();
        let from = l["said_start"].as_str().and_then(hm).map_or(found, |m| {
            // The nearest such time: a start corrected past midnight is not a day away.
            found + (m - found.rem_euclid(1440) + 720).rem_euclid(1440) - 720
        });
        let kind = match l["move"].as_str() {
            Some("NOTHING") => Said::Nothing,
            Some("CYCLE") => Said::Ride,
            Some("RUN") => Said::Run,
            _ => Said::Other,
        };
        // Only a stretch whose times were given is lifted: there the ring missed some of it, or, when
        // nothing was found at all, the whole of it.
        let least = said_minutes.map(|_| if minutes == 0 { kind.usual_met() } else { 3.0 });
        for m in from..from + said_minutes.unwrap_or(minutes).clamp(0, 1440) {
            out.insert(m, (kind, least));
            stretches.insert(m, if least.is_some() { i + 1 } else { 0 });
        }
    }
    Moves(out, stretches)
}

fn hm(s: &str) -> Option<i64> {
    let (h, m) = s.split_once(':')?;
    Some(h.parse::<i64>().ok()? * 60 + m.parse::<i64>().ok()?)
}

fn local_minute(l: &Value) -> Option<i64> {
    let mut d = l["day"].as_str()?.split('-');
    let day = crate::days_from_civil(d.next()?.parse().ok()?, d.next()?.parse().ok()?, d.next()?.parse().ok()?);
    Some(day * 1440 + hm(l["start"].as_str()?)?)
}

impl Moves {
    /// The minute's MET as it should count, and whether steps can have been taken in it.
    pub fn met(&self, minute: i64, met: f64) -> (f64, bool) {
        match self.0.get(&minute) {
            Some((Said::Nothing, _)) => (met.min(1.2), false),
            Some((kind, least)) => (least.map_or(met, |l| met.max(l)), *kind != Said::Ride),
            None => (met, true),
        }
    }

    /// Which stretch with told times a minute is in, 0 for none: a ride told until noon and the walk
    /// from two minutes past are two.
    pub fn stretch(&self, minute: i64) -> usize {
        self.1.get(&minute).copied().unwrap_or(0)
    }

    /// The minutes that count although the ring may have sent nothing for them.
    pub fn told(&self) -> impl Iterator<Item = i64> + '_ {
        self.0.iter().filter(|(_, (kind, least))| *kind != Said::Nothing && least.is_some()).map(|(m, _)| *m)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const H: f64 = 3600.0;

    fn awake(a: &[(f64, f64)]) -> Sleep {
        Sleep { awake: a.iter().map(|(a, b)| (a * H, b * H)).collect(), ..Default::default() }
    }
    fn hours(v: Option<Vec<(f64, f64)>>) -> Option<Vec<(f64, f64)>> {
        v.map(|v| v.into_iter().map(|(a, b)| (a / H, b / H)).collect())
    }

    #[test]
    fn a_whole_sofa_goes_and_other_sleep_is_left_alone() {
        let film = awake(&[(21.25, 22.5)]);
        assert_eq!(film.of(21.25 * H, 22.5 * H), Some(vec![]));
        // The bounds moved a little with the next sync.
        assert_eq!(film.of(21.0 * H, 22.75 * H), Some(vec![]));
        assert_eq!(film.of(23.5 * H, 31.0 * H), None);
    }

    #[test]
    fn a_night_that_grew_out_of_the_sofa_keeps_the_night() {
        let film = awake(&[(21.0, 22.5)]);
        assert_eq!(hours(film.of(21.0 * H, 31.0 * H)), Some(vec![(22.5, 31.0)]));
        assert_eq!(hours(film.of(13.0 * H, 31.0 * H)), Some(vec![(13.0, 21.0), (22.5, 31.0)]));
        assert_eq!(hours(awake(&[(20.0, 21.0), (20.5, 22.0)]).of(20.0 * H, 23.5 * H)), Some(vec![(22.0, 23.5)]));
    }

    #[test]
    fn only_the_wrong_end_is_moved_and_only_on_the_same_sleep() {
        let one = |t: Times| Sleep { times: vec![t], ..Default::default() };
        let woke = one(Times { found: (23.0 * H, 31.0 * H), start: None, end: Some(30.0 * H) });
        assert_eq!(hours(woke.of(23.0 * H, 31.0 * H)), Some(vec![(23.0, 30.0)]));
        // The start is still the ring's to move.
        assert_eq!(hours(woke.of(23.5 * H, 31.25 * H)), Some(vec![(23.5, 30.0)]));
        assert_eq!(woke.of(47.0 * H, 55.0 * H), None);
        // A nap corrected to end at 15 was later joined to the night: the night does not end at 15.
        let nap = one(Times { found: (14.0 * H, 16.0 * H), start: None, end: Some(15.0 * H) });
        assert_eq!(nap.of(14.0 * H, 31.0 * H), None);
        let backwards = one(Times { found: (23.0 * H, 24.0 * H), start: Some(23.9 * H), end: None });
        assert_eq!(backwards.of(23.0 * H, 24.0 * H), None);
    }

    #[test]
    fn a_sleep_need_is_read_only_when_it_makes_sense() {
        let dir = std::env::temp_dir().join(format!("oura-need-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = dir.join("oura.db");
        assert_eq!(read_sleep_need(&db), None);
        for (text, need) in [(r#"{"hours":7.0}"#, Some(25200)), (r#"{"hours":7.25}"#, Some(26100)), (r#"{"hours":70}"#, None), ("{}", None), ("no", None)] {
            std::fs::write(dir.join("sleep_need.json"), text).unwrap();
            assert_eq!(read_sleep_need(&db), need, "{text}");
        }
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn movement_counts_as_it_was_told() {
        let dir = std::env::temp_dir().join(format!("oura-moves-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            dir.join("movement.json"),
            r#"{"labels":[
                {"day":"1970-01-02","start":"10:00","minutes":20,"move":"NOTHING"},
                {"day":"1970-01-02","start":"12:00","minutes":20,"move":"CYCLE"},
                {"day":"1970-01-02","start":"00:05","minutes":10,"move":"WALK","said_start":"23:55","said_minutes":30},
                {"day":"1970-01-02","start":"18:00","minutes":0,"move":"RUN","said_start":"18:00","said_minutes":15},
                {"day":"nonsense"}]}"#,
        )
        .unwrap();
        let m = read_moves(&dir.join("oura.db"));
        assert_eq!(m.met(1440 + 605, 5.0), (1.2, false));
        assert_eq!(m.met(1440 + 620, 5.0), (5.0, true));
        assert_eq!(m.met(1440 + 725, 2.0), (2.0, false));
        // Corrected to five to twelve the evening before, for half an hour.
        assert_eq!(m.met(1435, 1.4), (3.0, true));
        assert_eq!(m.met(1464, 4.0), (4.0, true));
        assert_eq!(m.met(1465, 1.4), (1.4, true));
        // A run the ring saw nothing of. Only told times are filled in, not a kind alone.
        assert_eq!(m.met(1440 + 1080, 1.1), (8.0, true));
        assert_eq!(m.told().count(), 30 + 15);
        assert_eq!(read_moves(Path::new("/nowhere/oura.db")).met(5, 2.0), (2.0, true));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
