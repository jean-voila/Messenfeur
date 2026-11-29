//! Sequenced event streams: a snapshot at a known sequence, then numbered batches of changes.
//!
//! The client may only advance its sequence over contiguous changes. A batch that starts past
//! the next expected number reveals missing changes, which must be fetched before the batch
//! can be applied. A snapshot opens a new generation; anything addressed to an older
//! generation is stale and dropped.

use std::collections::BTreeMap;

/// Position of a batch relative to the last applied sequence, from its bounds alone.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BatchPosition {
    /// The batch has no bounds to compare.
    NoBounds,
    /// Everything in it is already applied.
    Older,
    /// It starts at or before the last applied sequence and goes further.
    Overlap,
    /// Changes are missing between the last applied sequence and the batch.
    Gap,
    /// It starts exactly after the last applied sequence.
    Contiguous,
}

/// Classifies a batch with the same tests, in the same order, as Instagram's own client.
pub fn classify(applied: i64, min: Option<i64>, max: Option<i64>) -> BatchPosition {
    let (Some(min), Some(max)) = (min, max) else {
        return BatchPosition::NoBounds;
    };
    if max - applied < 0 {
        BatchPosition::Older
    } else if min - applied < 1 {
        BatchPosition::Overlap
    } else if min - applied > 1 {
        BatchPosition::Gap
    } else {
        BatchPosition::Contiguous
    }
}

/// Result of offering changes to a stream.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Offer<T> {
    /// Changes to apply now, in sequence order. Commit them together with `applied`.
    pub apply: Vec<(i64, T)>,
    /// Sequence the stream reached once `apply` is committed.
    pub applied: i64,
    /// Inclusive range still missing before held changes can be applied.
    pub missing: Option<(i64, i64)>,
}

#[derive(Debug, Clone)]
pub struct SequencedStream<T> {
    generation: u64,
    applied: i64,
    held: BTreeMap<i64, T>,
}

impl<T> SequencedStream<T> {
    /// Starts from a snapshot taken at `sequence`.
    pub fn from_snapshot(generation: u64, sequence: i64) -> SequencedStream<T> {
        SequencedStream { generation, applied: sequence, held: BTreeMap::new() }
    }

    pub fn generation(&self) -> u64 {
        self.generation
    }

    pub fn applied(&self) -> i64 {
        self.applied
    }

    /// Replaces the state with a newer snapshot. A snapshot of an older generation is ignored
    /// and `false` is returned.
    pub fn reset(&mut self, generation: u64, sequence: i64) -> bool {
        if generation < self.generation {
            return false;
        }
        self.generation = generation;
        self.applied = sequence;
        self.held.clear();
        true
    }

    /// Offers numbered changes. Already applied numbers are dropped, the contiguous run is
    /// returned for application, and the rest is held until the missing range arrives.
    /// Changes for another generation are ignored.
    pub fn offer(&mut self, generation: u64, changes: impl IntoIterator<Item = (i64, T)>) -> Offer<T> {
        if generation == self.generation {
            for (sequence, change) in changes {
                if sequence > self.applied {
                    self.held.entry(sequence).or_insert(change);
                }
            }
        }
        let mut apply = Vec::new();
        while let Some(entry) = self.held.first_entry() {
            if *entry.key() != self.applied + 1 {
                break;
            }
            let (sequence, change) = entry.remove_entry();
            self.applied = sequence;
            apply.push((sequence, change));
        }
        let missing = self.held.keys().next().map(|first| (self.applied + 1, first - 1));
        Offer { apply, applied: self.applied, missing }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classification_follows_the_reference_order() {
        assert_eq!(classify(500, None, None), BatchPosition::NoBounds);
        assert_eq!(classify(500, Some(492), Some(499)), BatchPosition::Older);
        assert_eq!(classify(500, Some(499), Some(500)), BatchPosition::Overlap);
        assert_eq!(classify(500, Some(499), Some(501)), BatchPosition::Overlap);
        assert_eq!(classify(500, Some(501), Some(502)), BatchPosition::Contiguous);
        assert_eq!(classify(500, Some(502), Some(503)), BatchPosition::Gap);
    }

    #[test]
    fn gap_is_held_until_caught_up() {
        let mut stream = SequencedStream::from_snapshot(1, 500);
        let first = stream.offer(1, [(501, 'a'), (502, 'b'), (503, 'c')]);
        assert_eq!(first.apply.len(), 3);
        assert_eq!(first.missing, None);

        let held = stream.offer(1, [(506, 'f'), (507, 'g'), (508, 'h')]);
        assert!(held.apply.is_empty());
        assert_eq!(held.applied, 503);
        assert_eq!(held.missing, Some((504, 505)));

        let caught_up = stream.offer(1, [(504, 'd'), (505, 'e')]);
        let order: String = caught_up.apply.iter().map(|(_, change)| *change).collect();
        assert_eq!(order, "defgh");
        assert_eq!(caught_up.applied, 508);
        assert_eq!(caught_up.missing, None);
    }

    #[test]
    fn overlap_applies_only_the_new_suffix() {
        let mut stream = SequencedStream::from_snapshot(1, 500);
        let offer = stream.offer(1, [(499, 'x'), (500, 'y'), (501, 'z')]);
        assert_eq!(offer.apply, vec![(501, 'z')]);
    }

    #[test]
    fn internal_hole_stops_the_sequence() {
        let mut stream = SequencedStream::from_snapshot(1, 500);
        let offer = stream.offer(1, [(501, 'a'), (503, 'c')]);
        assert_eq!(offer.apply, vec![(501, 'a')]);
        assert_eq!(offer.missing, Some((502, 502)));
    }

    #[test]
    fn stale_generation_is_ignored() {
        let mut stream = SequencedStream::from_snapshot(2, 500);
        assert!(stream.offer(1, [(501, 'a')]).apply.is_empty());
        assert!(!stream.reset(1, 900));
        assert_eq!(stream.applied(), 500);
        assert!(stream.reset(3, 900));
        assert_eq!(stream.offer(3, [(901, 'b')]).apply, vec![(901, 'b')]);
    }
}
