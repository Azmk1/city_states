/**
 * The founding of a world's initial human population: one explicit, atomic transaction that creates
 * people who existed before the record began.
 *
 * <p>A founder is not a birth. Fertility V1 can bring a person into the world by
 * {@code docs/adr/0017-birth-transaction.md} and writes a {@code PersonBorn} fact saying so; a
 * founder is the other case entirely — an identity whose life the simulation did not witness, and
 * which therefore has no fact to point at. A forty-year-old present at the world's first tick is not
 * a birth that happened there, and recording one would make the history file claim the world began
 * with forty simultaneous births, which is a false statement about the past rather than a harmless
 * convenience ({@code docs/adr/0006-world-history.md}).
 *
 * <p>So the whole of this package is a request, not a system. Nothing here ticks, nothing here
 * schedules, and no rule in this package ever proposes a person: the caller states a population
 * explicitly, and {@code WorldSimulation.commitFounding} either commits all of it or refuses all of
 * it, leaving the world byte-for-byte as it was. Half a civilization founded out of a malformed
 * initialization plan is a worse outcome than none, which is why this is one transaction rather than
 * a batch that reports per-element outcomes the way a recurring demographic window does.
 *
 * <p><b>No policy lives here.</b> There is no founder count, no age distribution, no pairing rule
 * and no household rule in this package, and nothing in it persists: a founder carries no flag and no
 * ordinal after the commit, and is afterwards an ordinary person subject to the same ageing,
 * fertility, mortality, household, kinship and persistence contracts as everyone else. Whether a
 * world is founded at all, and with what, belongs to the bootstrap and the founding policy that
 * follow ({@code docs/adr/0047-batched-founding-commit.md}).
 *
 * <p>Nothing in this package knows about Minecraft. A founding population is logical state: no chunk
 * is loaded, no entity is created, and no block exists.
 */
package com.citystates.simulation.founding;
