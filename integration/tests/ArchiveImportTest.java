// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

/** In-memory tokens only. No Android, file picker, accounts or archive data required. */
public final class ArchiveImportTest {
  private static int checks;

  private static void check(boolean condition) {
    if (!condition) throw new AssertionError("ArchiveImport check " + (checks + 1));
    checks++;
  }

  private static Object read(ArchiveImport<String> gate) {
    check(gate.beginPicker());
    Object token = gate.picked(true);
    check(token != null);
    return token;
  }

  public static void main(String[] args) {
    ArchiveImport<String> gate = new ArchiveImport<>();
    check(!gate.beginPicker() && gate.picked(true) == null);
    check(gate.select(0, 10));
    // A synchronous launch failure has no outstanding result. Retry immediately.
    check(gate.beginPicker());
    check(gate.picked(false) == null && !gate.busy() && gate.pendingSlot() == -1);
    check(gate.picked(true) == null);
    // A successful launch keeps the fixed request code reserved across an account change.
    check(gate.beginPicker() && gate.select(1, 11));
    check(gate.busy() && !gate.beginPicker());
    check(gate.picked(true) == null && !gate.busy());
    check(gate.select(0, 10));
    check(gate.beginPicker() && !gate.beginPicker());
    check(!gate.loggedOut(1) && gate.pendingSlot() == 0);
    check(!gate.select(0, 10)); // Picker-induced pause, same owner.
    Object first = gate.picked(true);
    check(first != null && gate.picked(true) == null);
    check(gate.complete(first, "one"));
    check(!gate.loggedOut(1) && gate.busy());
    check(gate.take(false) == null && gate.busy());
    check(!gate.select(0, 10));
    check("one".equals(gate.take(true)) && gate.take(true) == null);
    check(!gate.complete(first, "duplicate"));

    Object old = read(gate);
    check(gate.loggedOut(0) && !gate.loggedOut(0)); // Reusing the slot never revives an old ticket.
    check(!gate.busy() && !gate.beginPicker());
    check(gate.select(0, 10));
    Object current = read(gate);
    check(!gate.complete(old, "late") && !gate.complete(old, null));
    check(gate.busy() && !gate.beginPicker() && gate.take(true) == null);
    check(gate.complete(current, "new") && "new".equals(gate.take(true)));

    Object deferred = read(gate);
    check(gate.complete(deferred, "paused") && gate.take(false) == null);
    check(gate.select(1, 10) && gate.take(true) == null);
    Object reusedSlot = read(gate);
    check(gate.select(1, 11) && !gate.complete(reusedSlot, "wrong owner"));
    Object backend = read(gate);
    check(gate.select(1, -11) && !gate.complete(backend, "wrong backend"));
    check(gate.beginPicker());
    check(gate.select(1, 0));
    check(gate.select(1, 11) && !gate.beginPicker());
    check(gate.picked(true) == null && !gate.busy());
    check(gate.beginPicker() && gate.picked(false) == null && !gate.busy());
    Object failed = read(gate);
    check(gate.complete(failed, null) && !gate.busy());
    Object hidden = read(gate);
    check(gate.select(1, 0) && !gate.complete(hidden, "hidden") && !gate.beginPicker());
    check(gate.select(0, 12));
    Object finalRead = read(gate);
    gate.destroy();
    check(!gate.complete(finalRead, "destroyed") && gate.take(true) == null);
    check(!gate.select(0, 12) && !gate.beginPicker() && !gate.busy());
    System.out.println("ArchiveImport: " + checks + " checks passed");
  }
}
