// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.lab.routing;

import static org.fluxgram.lab.routing.ManualRoutingLab.Account.*;
import static org.fluxgram.lab.routing.ManualRoutingLab.Observation.*;
import static org.fluxgram.lab.routing.ManualRoutingLab.Route.*;
import static org.fluxgram.lab.routing.ManualRoutingLab.State.*;

import java.util.Optional;
import org.fluxgram.lab.routing.ManualRoutingLab.Account;
import org.fluxgram.lab.routing.ManualRoutingLab.Choice;
import org.fluxgram.lab.routing.ManualRoutingLab.Route;
import org.fluxgram.lab.routing.ManualRoutingLab.State;

public final class ManualRoutingLabTest {
    private static void expect(ManualRoutingLab lab, Account account, State state, Route route) {
        if (lab.state(account) != state ||
                !lab.simulatedRoute(account).equals(Optional.ofNullable(route))) {
            throw new AssertionError(account + ": expected " + state + " " + route
                    + ", got " + lab.state(account) + " " + lab.simulatedRoute(account));
        }
    }

    private static void check(boolean condition) {
        if (!condition) {
            throw new AssertionError("unexpected observation result");
        }
    }

    private static void exercise(Account actor, Account other, Route first, Route second) {
        ManualRoutingLab lab = new ManualRoutingLab();
        expect(lab, actor, UNBOUND, null);
        expect(lab, other, UNBOUND, null);
        Choice original = lab.select(actor, first);
        Choice neighbor = lab.select(other, second);
        expect(lab, actor, PENDING, null);
        expect(lab, other, PENDING, null);
        check(lab.simulate(neighbor, PASS));
        expect(lab, actor, PENDING, null);
        check(lab.simulate(original, PASS));
        expect(lab, actor, READY, first);
        expect(lab, other, READY, second);

        check(lab.simulate(original, FAILURE));
        expect(lab, actor, BLOCKED, null);
        check(!lab.simulate(original, PASS));
        expect(lab, actor, BLOCKED, null);
        expect(lab, other, READY, second);

        Route replacement = first == BLUE ? GREEN : BLUE;
        Choice changed = lab.select(actor, replacement);
        expect(lab, actor, PENDING, null);
        check(!lab.simulate(original, PASS));
        expect(lab, actor, PENDING, null);
        check(lab.simulate(changed, PASS));
        expect(lab, actor, READY, replacement);
        expect(lab, other, READY, second);

        lab.revoke(actor);
        lab.revoke(actor);
        check(!lab.simulate(changed, PASS));
        expect(lab, actor, UNBOUND, null);
        expect(lab, other, READY, second);
        Choice repeated = lab.select(actor, replacement);
        check(!lab.simulate(changed, PASS));
        expect(lab, actor, PENDING, null);
        check(lab.simulate(repeated, PASS));
        check(!lab.simulate(changed, FAILURE));
        expect(lab, actor, READY, replacement);
        check(lab.simulate(neighbor, FAILURE));
        expect(lab, other, BLOCKED, null);
        expect(lab, actor, READY, replacement);
    }

    private static void invalidEvidence() {
        ManualRoutingLab lab = new ManualRoutingLab();
        Choice a = lab.select(A, BLUE);
        Choice b = lab.select(B, GREEN);
        check(lab.simulate(a, PASS));
        check(lab.simulate(b, PASS));
        check(lab.simulate(a, null));
        expect(lab, A, BLOCKED, null);
        check(!lab.simulate(null, PASS));

        ManualRoutingLab fresh = new ManualRoutingLab();
        expect(fresh, B, UNBOUND, null);
        fresh.select(B, GREEN);
        check(!fresh.simulate(b, PASS));
        expect(fresh, B, PENDING, null);
        expect(lab, B, READY, GREEN);
        try {
            lab.select(B, null);
            throw new AssertionError("accepted missing route");
        } catch (IllegalArgumentException expected) {
            expect(lab, B, UNBOUND, null);
        }
        check(!lab.simulate(b, PASS));
        expect(lab, A, BLOCKED, null);
    }

    public static void main(String[] args) {
        int scenarios = 0;
        for (Account actor : Account.values()) {
            for (Route first : Route.values()) {
                for (Route second : Route.values()) {
                    exercise(actor, actor == A ? B : A, first, second);
                    scenarios++;
                }
            }
        }
        invalidEvidence();
        System.out.println("ManualRoutingLab PASS: " + scenarios
                + " account/route scenarios + 1 invalid evidence scenario (simulation only)");
    }
}
