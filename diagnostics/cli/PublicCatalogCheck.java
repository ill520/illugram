// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.diagnostics;

import java.time.Instant;
import java.util.Arrays;
import java.security.MessageDigest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Explicitly opt-in host runner, never included in the APK or the default test suite. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE, sdk=34)
public class PublicCatalogCheck {
  @Test public void singleFetch() throws Exception {
    if (!"ROUTER".equals(System.getProperty("fluxgram.public.check"))) {
      throw new IllegalStateException("Use the separate opt-in command for the public catalog.");
    }
    System.out.println("started_utc="+Instant.now()+" transport=host_JVM parser=Android_API_34");
    Probe.Result r=new Probe().run(Probe.Site.ROUTER);
    System.out.println("endpoint="+r.site.address+" local_dns_resolved="+r.resolved+" cipher="+r.cipher+
         " http="+r.status+" transport_outcome="+r.outcome);
    if (r.outcome!=Probe.Outcome.READY) throw new AssertionError("No catalog retrieved");
    try {
      StringBuilder hash=new StringBuilder();
      for(byte b:MessageDigest.getInstance("SHA-256").digest(r.payload))
        hash.append(String.format(java.util.Locale.ROOT,"%02x", b&255));
      System.out.println("received_bytes="+r.payload.length+" sha256="+hash);
      System.out.println("distinct_model_ids="+Catalog.parse(r.payload).size());
    } finally {Arrays.fill(r.payload,(byte)0);}
  }
}
