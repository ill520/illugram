// SPDX-License-Identifier: GPL-3.0-or-later
package org.fluxgram.mobile;

import android.os.Handler;
import android.os.Looper;
import java.util.*;
import java.util.function.Consumer;
import org.drinkless.tdlib.JsonClient;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One receiver per process, owned by ClientApp. Keep all mutable routing state on the main loop.
 */
final class TdBus {
  // Local terminal event. It must never stand in for TDLib's authorizationStateClosed.
  static final String TRANSPORT_FAILED = "clientTransportFailed";

  static final class Unavailable extends IllegalStateException {
    final boolean busy;

    Unavailable(boolean busy) {
      this.busy = busy;
    }
  }

  interface Backend {
    int start();

    void send(int id, String request);

    String receive();
  }

  static final class Native implements Backend {
    public int start() {
      System.loadLibrary("tdjsonjava");
      JsonClient.execute(
          Wire.obj("setLogStream", "log_stream", Wire.obj("logStreamEmpty")).toString());
      JsonClient.execute(Wire.obj("setLogVerbosityLevel", "new_verbosity_level", 0).toString());
      return JsonClient.createClientId();
    }

    public void send(int id, String request) {
      JsonClient.send(id, request);
    }

    public String receive() {
      return JsonClient.receive(0.5);
    }
  }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Backend backend;
  private final Map<Integer, Channel> channels = new HashMap<>();
  private final boolean nativeReceiver;
  private volatile boolean disabled;
  private volatile boolean live;
  private Thread worker;
  private long sequence;

  TdBus(Backend backend, boolean autoReceive) {
    this.backend = backend;
    this.nativeReceiver = autoReceive;
  }

  final class Channel implements Wire {
    final int id;
    private final String database;
    private final Map<String, Reply> pending = new HashMap<>();
    private Consumer<JSONObject> updates;
    private boolean shutting;

    private Channel(int id, String database, Consumer<JSONObject> updates) {
      this.id = id;
      this.database = database;
      this.updates = updates;
    }

    final class Reply implements Runnable {
      final String key;
      final Consumer<JSONObject> callback;

      Reply(String key, Consumer<JSONObject> callback) {
        this.key = key;
        this.callback = callback;
      }

      void finish(JSONObject value) {
        if (pending.remove(key) != this) return;
        ui.removeCallbacks(this);
        callback.accept(value);
      }

      public void run() {
        finish(Wire.failure(-2));
      }
    }

    @Override
    public void send(JSONObject request, Consumer<JSONObject> callback) {
      if (Thread.currentThread() != ui.getLooper().getThread())
        throw new IllegalStateException("TD client is confined to the UI thread");
      if (disabled || shutting || updates == null || channels.get(id) != this) {
        if (callback != null) callback.accept(Wire.failure(-1));
        return;
      }
      if (callback != null && pending.size() >= 384) {
        callback.accept(Wire.failure(-3));
        return;
      }
      String key = Long.toString(++sequence);
      Reply reply = callback == null ? null : new Reply(key, callback);
      if (reply != null) {
        pending.put(key, reply);
        ui.postDelayed(reply, 60000);
      }
      try {
        if (request == null || request.has("@extra") || request.has("@client_id"))
          throw new IllegalArgumentException("unexpected routing data");
        if (reply != null) request.put("@extra", key);
        backend.send(id, request.toString());
      } catch (JSONException | RuntimeException | LinkageError failure) {
        if (reply != null) reply.finish(Wire.failure(-1));
      } finally {
        if (request != null && reply != null) request.remove("@extra");
      }
    }

    boolean close() {
      if (disabled || shutting || updates == null) return false;
      shutting = true;
      for (Reply reply : pending.values()) ui.removeCallbacks(reply);
      pending.clear();
      try {
        backend.send(id, Wire.obj("close").toString());
        return true;
      } catch (LinkageError | RuntimeException failure) {
        transportFailed();
        return false;
      }
    }

    // A destroyed activity must not be kept alive while native shutdown is pending.
    boolean closeAndDetach() {
      boolean requested = close();
      updates = null;
      return requested;
    }

    private void accept(JSONObject msg) {
      if (msg.has("@extra")) {
        Reply call = pending.get(msg.optString("@extra", ""));
        if (call != null && !shutting) call.finish(msg);
      } else if ("updateAuthorizationState".equals(Wire.type(msg))
          && "authorizationStateClosed"
              .equals(Wire.type(msg.optJSONObject("authorization_state")))) {
        end(msg);
      } else if (!shutting && updates != null && Wire.type(msg).startsWith("update")) {
        updates.accept(msg);
      }
    }

    private void end(JSONObject terminal) {
      if (channels.get(id) != this) return;
      channels.remove(id);
      if (channels.isEmpty()) live = false;
      Consumer<JSONObject> listener = updates;
      updates = null;
      shutting = true;
      for (Reply reply : pending.values()) ui.removeCallbacks(reply);
      pending.clear();
      if (listener != null) listener.accept(terminal);
    }
  }

  Channel create(Consumer<JSONObject> listener) {
    return create("td-data", listener);
  }

  Channel create(String database, Consumer<JSONObject> listener) {
    if (disabled || listener == null || database == null) throw new Unavailable(false);
    for (Channel active : channels.values()) {
      if (nativeReceiver || database.equals(active.database)) throw new Unavailable(true);
    }
    int id = backend.start();
    if (id <= 0 || channels.containsKey(id)) throw new IllegalStateException("Invalid TDLib ID");
    Channel result = new Channel(id, database, listener);
    channels.put(id, result);
    live = true;
    if (nativeReceiver) ensureReceiver();
    return result;
  }

  // Native resources might still be in use. Don't start another client in this process.
  void transportFailed() {
    disabled = true;
    for (Channel c : new ArrayList<>(channels.values())) c.end(Wire.obj(TRANSPORT_FAILED));
  }

  /** Explicit routing key is mandatory, even when a single account is connected. */
  void accept(JSONObject packet) {
    if (packet == null) return;
    Channel target = channels.get(packet.optInt("@client_id", 0));
    if (target != null) target.accept(packet);
  }

  private void ensureReceiver() {
    if (worker != null || !live || disabled) return;
    worker = new Thread(this::loop, "fluxgram-td-receive");
    worker.setDaemon(true);
    worker.start();
  }

  private void loop() {
    try {
      while (live && !disabled) {
        String raw = backend.receive();
        if (raw == null || raw.isEmpty()) continue;
        try {
          JSONObject value = new JSONObject(raw);
          ui.post(() -> accept(value));
        } catch (JSONException ignored) {
          // Never print malformed network input.
        }
      }
    } catch (LinkageError | RuntimeException failure) {
      disabled = true;
      ui.post(this::transportFailed);
    } finally {
      ui.post(
          () -> {
            worker = null;
            ensureReceiver();
          });
    }
  }
}
