// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.lab.routing;

import java.util.EnumMap;
import java.util.Objects;
import java.util.Optional;

/** Sequential, in-memory exercise. A route is just a color in this simulation. */
public final class ManualRoutingLab {
    public enum Account { A, B }
    public enum Route { BLUE, GREEN }
    public enum Observation { PASS, FAILURE }
    public enum State { UNBOUND, PENDING, READY, BLOCKED }

    /** Identity distinguishes repeated manual choices of the same color. */
    public static final class Choice {
        private final Account account;
        private final Route route;
        private State state = State.PENDING;

        private Choice(Account account, Route route) {
            this.account = account;
            this.route = route;
        }
    }

    private final EnumMap<Account, Choice> choices = new EnumMap<>(Account.class);

    /** Every manual change invalidates any earlier observation for this account. */
    public Choice select(Account account, Route route) {
        Objects.requireNonNull(account, "account");
        if (route == null) {
            revoke(account);
            throw new IllegalArgumentException("missing route");
        }
        Choice choice = new Choice(account, route);
        choices.put(account, choice);
        return choice;
    }

    /** Block on failure or missing evidence. Only a fresh selection can clear a block. */
    public boolean simulate(Choice choice, Observation observation) {
        if (choice == null || choices.get(choice.account) != choice || choice.state == State.BLOCKED) {
            return false;
        }
        choice.state = observation == Observation.PASS ? State.READY : State.BLOCKED;
        return true;
    }

    public void revoke(Account account) {
        choices.remove(Objects.requireNonNull(account, "account"));
    }

    public State state(Account account) {
        Choice choice = choices.get(Objects.requireNonNull(account, "account"));
        return choice == null ? State.UNBOUND : choice.state;
    }

    public Optional<Route> simulatedRoute(Account account) {
        if (state(account) != State.READY) {
            return Optional.empty();
        }
        return Optional.of(choices.get(account).route);
    }
}
