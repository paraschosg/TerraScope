package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.List;

/**
 * A passive check. It reads one observed {@link HttpExchange} and reports findings; it never sends
 * anything and never attacks. A rule stays quiet on a clean response and must not throw on hostile
 * input.
 */
public interface PassiveRule {

    /** Stable identifier, used in logs and tests. */
    String id();

    /** Findings for this exchange; empty when there is nothing to report. */
    List<WebFinding> check(HttpExchange exchange);
}
