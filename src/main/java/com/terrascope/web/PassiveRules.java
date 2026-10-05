package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.WebFinding;

import java.util.ArrayList;
import java.util.List;

/**
 * The passive rule set. Each rule is a small class so the set is clear and testable. Running a rule
 * never sends anything and never attacks; a rule that throws on one exchange is logged and skipped
 * so one bad input cannot stop the review.
 */
public final class PassiveRules {

    private static final List<PassiveRule> RULES = List.of(
            new SecurityHeadersRule(),
            new CookieSecurityRule(),
            new VersionDisclosureRule(),
            new StackTraceRule(),
            new MixedContentRule(),
            new InsecureFormRule(),
            new CacheControlRule(),
            new CorsRule(),
            new InternalDisclosureRule(),
            new TlsRule(),
            new CharsetRule());

    private PassiveRules() {
    }

    /** The rules, in a stable order. */
    public static List<PassiveRule> all() {
        return RULES;
    }

    /** Runs every rule against one exchange and collects the findings. Never throws. */
    public static List<WebFinding> runAll(HttpExchange exchange) {
        List<WebFinding> findings = new ArrayList<>();
        for (PassiveRule rule : RULES) {
            try {
                findings.addAll(rule.check(exchange));
            } catch (RuntimeException faulty) {
                System.getLogger(PassiveRules.class.getName())
                        .log(System.Logger.Level.WARNING, "Passive rule " + rule.id() + " failed", faulty);
            }
        }
        return findings;
    }
}
