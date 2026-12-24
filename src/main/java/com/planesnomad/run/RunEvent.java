package com.planesnomad.run;

/**
 * One line of a run's history: a fight, a reward, an event and the choice made in it.
 *
 * @param act    act it happened in
 * @param floor  floor it happened on
 * @param node   map node it happened at
 * @param kind   e.g. "fight", "reward", "event", "choice", "start"
 * @param detail what happened, in words ("Won against Merfolk Tidecaller", "Took Shock")
 */
public record RunEvent(int act, int floor, String node, String kind, String detail) { }
