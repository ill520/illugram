// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

/** The bundled tool manifest is closed. No external declarations, paths, actions or strings. */
final class LocalTool {
  static final String NAME = "字符计数";
  static final String ID = "org.fluxgram.example.count";
  static final int VERSION = 1, COUNT = 1, RESULT = 2;
  static final int EXAMPLES = 3;
  private LocalTool() {}

  static String example(int id) {
    switch (id) {
      case 1: return "周五开会";
      case 2: return "下周见 👋";
      case 3: return "Android 计划";
      default: throw new IllegalArgumentException("Unknown sample");
    }
  }

  static boolean permitted(int operation, int version, int sample) {
    return operation == COUNT && version == VERSION && sample >= 1 && sample <= EXAMPLES;
  }

  /** Explicit, one-use ticket. Neither process serializes it or retains any owner data. */
  static final class Permit {
    private final int sample;
    private final long started;
    private boolean dispatched, closed;
    Permit(int sample, long now) {
      if (!permitted(COUNT, VERSION, sample)) throw new IllegalArgumentException("Unknown sample");
      this.sample = sample;
      started = now;
    }
    void close() { closed = true; }
    private boolean within(long now) { return !closed && now >= started && now - started < 15000L; }
    int dispatch(long now) {
      if (dispatched || !within(now)) { close(); return 0; }
      dispatched = true;
      return sample;
    }
    // The outputs of the three packaged fixtures are known in advance.
    private int expected() { return sample == 1 ? 4 : sample == 2 ? 5 : 10; }
    boolean accept(long now, int action, int sampleId, int count, boolean separateUid) {
      boolean valid = dispatched && within(now) && separateUid && action == RESULT &&
          sampleId == sample && count == expected();
      close();
      return valid;
    }
  }
}
