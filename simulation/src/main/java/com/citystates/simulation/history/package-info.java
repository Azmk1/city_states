/**
 * The world's history: append-only, chronologically ordered facts about things that happened.
 *
 * <p>This package is deliberately narrow. It is not an event system: nothing here dispatches,
 * subscribes or rebuilds state, and there is no generic name/payload event type. A fact is a record
 * about the world that a reader can pattern-match on, and {@link com.citystates.simulation.history.WorldHistory}
 * is an ordered log with two operations: append and read.
 *
 * <p>History is also not the source of truth. Settlements, people and the clock remain authoritative
 * state;
 * a fact describes what was true at a moment and stays as it was recorded. Where the two overlap,
 * the fact wins about the past and the state wins about the present.
 */
package com.citystates.simulation.history;
