#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-2.0-or-later
# Isolated fixtures. The separate signature preflight checks the APIs in the real hosts.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
dir=$(mktemp -d "$PWD/build/hosts.XXXXXX")
cat > "$dir/UserConfig.java" <<'EOF'
package org.telegram.messenger;
public class UserConfig {
  public static final int MAX_ACCOUNT_COUNT=2;
  public static boolean isValidAccount(int slot) {return slot==0 || slot==1;}
}
EOF
cat > "$dir/HiddenAccountHelper.java" <<'EOF'
package it.belloworld.mercurygram;
public class HiddenAccountHelper {
  public static boolean isVisibleActivatedAccount(int slot){return slot==0;}
}
EOF
cat > "$dir/MgVault.java" <<'EOF'
package it.belloworld.mercurygram.vault;
public class MgVault {
  public static long channelId(int slot){return slot==0 ? 17L : 24L;}
  public static boolean isVaultDialog(int slot,long id){return slot==0 && id==-17;}
}
EOF
cat > "$dir/MgVaultCrypto.java" <<'EOF'
package it.belloworld.mercurygram.vault;
public class MgVaultCrypto {
  public static boolean isVaultMessage(CharSequence s){return s!=null && s.toString().startsWith("test-vault:");}
}
EOF
cat > "$dir/MessageObject.java" <<'EOF'
package org.telegram.messenger;
public class MessageObject {
  public static class Message { public String message; }
  public Message messageOwner = new Message();
  public boolean deleted,mgDeletedGhost;
  public String mgVaultText;
}
EOF
cat > "$dir/Check.java" <<'EOF'
package org.telegram.ui;
import org.telegram.messenger.MessageObject;
public class Check {
  public static void main(String[] args) {
    boolean mercury=args[0].equals("mercurygram");
    assert FluxHost.account(0);
    assert FluxHost.account(1)!=mercury;
    assert !FluxHost.account(-1);
    assert !FluxHost.account(9);
    assert !FluxHost.dialog(0,0);
    assert FluxHost.dialog(0,-18);
    assert FluxHost.dialog(0,-17)!=mercury;
    MessageObject m=new MessageObject();
    assert FluxHost.preview(m);
    m.deleted=true;
    assert !FluxHost.preview(m);
    if (mercury) {
      assert !FluxHost.dialog(1,-18);
      assert !FluxHost.dialog(0,-24);
      assert FluxHost.dialog(0,24);
      assert !FluxHost.dialog(-1,44);
      m.deleted=false; m.mgDeletedGhost=true;
      assert !FluxHost.preview(m);
      m.mgDeletedGhost=false; m.mgVaultText="test";
      assert !FluxHost.preview(m);
      m.mgVaultText=null; m.messageOwner.message="test-vault:opaque";
      assert !FluxHost.preview(m);
      m.messageOwner=null;
      assert !FluxHost.preview(m);
      assert !FluxHost.preview(null);
    }
    System.out.println(args[0]+" host policy OK ("+(mercury?18:9)+" checks, simulated host)");
  }
}
EOF
for host in official mercurygram; do
  mkdir -p "$dir/$host"
  javac -J-XX:TieredStopAtLevel=1 --release 17 -d "$dir/$host" "$dir"/*.java "hosts/$host/src/org/telegram/ui/FluxHost.java"
  java -ea -cp "$dir/$host" org.telegram.ui.Check "$host"
done

# Keep these fixtures separate from the host mocks and out of the Android overlay.
mkdir -p "$dir/policy"
javac -J-XX:TieredStopAtLevel=1 --release 17 -encoding UTF-8 -d "$dir/policy" \
  core/src/org/fluxgram/core/*.java integration/tests/fixtures/*.java integration/tests/FluxPolicyTest.java \
  integration/src/org/telegram/ui/FluxPolicy.java
java -ea -cp "$dir/policy" org.telegram.ui.FluxPolicyTest
mkdir -p "$dir/events"
javac -J-XX:TieredStopAtLevel=1 --release 17 -encoding UTF-8 -d "$dir/events" \
  "$dir/UserConfig.java" integration/tests/events/*.java integration/src/org/telegram/ui/{FluxUpdates,ArchiveImport}.java
java -ea -cp "$dir/events" org.telegram.ui.FluxUpdatesTest
mkdir -p "$dir/import"
javac -J-XX:TieredStopAtLevel=1 --release 8 -Xlint:-options -encoding UTF-8 -d "$dir/import" \
  integration/src/org/telegram/ui/ArchiveImport.java integration/tests/ArchiveImportTest.java
java -ea -cp "$dir/import" org.telegram.ui.ArchiveImportTest
