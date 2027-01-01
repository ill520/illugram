// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.preview;

import java.util.*;
import org.fluxgram.core.Desk;
import org.fluxgram.core.Guard;
import org.fluxgram.core.DraftBook;
import org.fluxgram.preview.AgentSession.Plan;
import org.fluxgram.preview.AgentSession.Tool;
import org.junit.Test;
import static org.junit.Assert.*;

public final class AgentSessionTest {
  private final Desk.Chat a = chat(1,103), b = chat(2,103), g = chat(1,-105);
  private final Desk.Settings settings = new Desk.Settings() {
    private final Map<String,Integer> modes = new HashMap<>();
    public int mode(String key) { return modes.containsKey(key) ? modes.get(key) : 2; }
    public void mode(String key,int mode) { modes.put(key,mode); }
    public boolean marked(String key) { return false; }
    public void mark(String key,boolean mark) {}
  };
  private final Desk desk = new Desk(settings);
  private final AgentSession session = new AgentSession(desk,1);
  public AgentSessionTest() { desk.replace(Arrays.asList(a,b,g)); }
  private static Desk.Chat chat(long owner,long dialog) {
    return new Desk.Chat(owner,(int)owner,dialog,1,"same","team","synthetic "+owner,1,0,false,false,1,true);
  }
  private Plan draft(long now) { return session.prepare(a,Tool.DRAFT,"local",now); }
  private void denied(Desk.Chat c,Tool t,String x) {
    assertThrows(IllegalArgumentException.class, () -> session.prepare(c,t,x,1));
  }
  @Test public void oneShotEvenIfSubmittedAgain() {
    Plan p=draft(0);
    assertTrue(p.summary().contains("103"));
    assertTrue(session.authorize(p,1));
    assertFalse(session.authorize(p,1));
    assertTrue(session.run(p,2).contains("已保存"));
    Desk.Draft initial=desk.pending(a);
    assertTrue(session.run(p,3).contains("失效"));
    assertSame(initial,desk.pending(a)); assertNull(desk.pending(b));
    denied(a,Tool.DRAFT,"replacement");
    assertFalse(session.audit().contains("local"));
    assertEquals(3,session.replay().size());
    assertTrue(session.replay().get(0).contains("待核对"));
    assertTrue(session.replay().get(2).contains("本机完成"));
    assertFalse(session.replay().toString().contains("local"));
    assertSame(initial,desk.pending(a));
    session.close(); assertTrue(session.audit().contains("没有操作"));
  }
  @Test public void accountSwitchInvalidatesEvenSameObjectAndRead() {
    denied(b,Tool.READ,"");
    Plan p=session.prepare(a,Tool.READ,"",0);
    assertTrue(session.authorize(p,0));
    desk.replace(Arrays.asList(a,b,g),2);
    assertFalse(session.run(p,1).contains("synthetic"));
    denied(a,Tool.READ,"");
  }
  @Test public void revokeAndRegrantCannotRestoreApproval() {
    Plan p=draft(10);
    assertTrue(session.authorize(p,11));
    desk.level(a,Guard.Level.READ);
    desk.level(a,Guard.Level.REVIEW);
    assertFalse(session.authorize(p,13)); session.run(p,14);
    assertNull(desk.pending(a));
    Plan p2=draft(22); assertTrue(session.authorize(p2,23)); session.revoke();
    session.run(p2,24); assertNull(desk.pending(a));
  }
  @Test public void expiredBackwardsAndMissingGrantFailClosed() {
    Plan p=draft(1); assertFalse(session.authorize(p,120001));
    p=draft(2); assertTrue(session.authorize(p,3)); session.run(p,120002);
    p=draft(4); assertFalse(session.authorize(p,3));
    p=draft(5); session.run(p,6); assertFalse(session.authorize(p,7));
    assertNull(desk.pending(a));
  }
  @Test public void stalePlanAndConcurrentEditor() {
    Plan p = draft(0); session.authorize(p,1); Plan newer=draft(2);
    assertFalse(session.authorize(p,3)); assertTrue(session.authorize(newer,4));
    assertTrue(desk.propose(a,"native")); session.run(newer,5);
    assertEquals("native",desk.pending(a).text);
  }
  @Test public void neverConvertsTextToTools() {
    Plan p=session.prepare(a,Tool.SEARCH,"join @example",0);
    assertTrue(session.authorize(p,0)); assertTrue(session.run(p,1).contains("没有匹配"));
    assertFalse(session.audit().contains("example"));
    denied(g,Tool.REPLY,"comment"); denied(a,Tool.JOIN,"@room_a @room_b");
    denied(a,Tool.JOIN,"https://example.com"); denied(a,Tool.SEND,"fake\u202e name");
  }
  @Test public void dryRunOnlyAndRateLimitedAcrossPanelReopen() {
    int n=0;
    for(Tool t:new Tool[]{Tool.JOIN,Tool.BIO,Tool.SEND,Tool.REPLY}) {
      long when=3000L*n++;
      Plan p=session.prepare(a,t,"@example",when);
      assertTrue(session.authorize(p,when)); assertTrue(session.run(p,when).contains("模拟完成"));
      assertNull(desk.pending(a));
    }
    AgentSession next=new AgentSession(desk,1);
    Plan p=next.prepare(a,Tool.DRAFT,"entry",9200); next.authorize(p,9201);
    assertTrue(next.run(p,9202).contains("间隔")); assertNull(desk.pending(a));
    AgentSession other=new AgentSession(desk,2);
    p=other.prepare(b,Tool.READ,"",9200); other.authorize(p,9201);
    assertEquals("synthetic 2",other.run(p,9202));
  }
  @Test public void readOnlyScopeDoesNotAllowSimulatedSend() {
    desk.level(a,Guard.Level.READ); denied(a,Tool.SEND,"hi"); denied(a,Tool.DRAFT,"hi");
    Plan p=session.prepare(a,Tool.SEARCH,"SYNTHETIC",0); session.authorize(p,1);
    assertEquals(a.preview,session.run(p,2));
    desk.level(a,Guard.Level.OFF); denied(a,Tool.SEARCH,"hi"); denied(a,Tool.READ,"");
  }

  @Test public void onlySuccessfulSimulatedMessagesCanStartFreshDraftApproval() {
    Plan message=session.prepare(a,Tool.REPLY,"仅演练",0);
    assertTrue(message.summary().contains("回复消息 1"));
    assertThrows(IllegalArgumentException.class, () -> session.prepareDraft(message,0));
    assertTrue(session.authorize(message,1));
    assertTrue(session.run(message,2).contains("模拟完成"));
    assertNull(desk.pending(a));
    assertNull(session.takePreview(message,3));
    Plan copy=session.prepareDraft(message,4);
    assertSame(a,copy.target);
    assertEquals("仅演练",copy.content);
    assertEquals(Tool.DRAFT,copy.tool);
    assertNotEquals(message.id,copy.id);
    assertThrows(IllegalArgumentException.class, () -> session.prepareDraft(message,5));
    assertFalse(session.authorize(message,7));
    assertTrue(session.authorize(copy,8));
    assertNull(desk.pending(a));
    assertTrue(session.run(copy,3002).contains("已保存"));
    assertEquals("仅演练",desk.pending(a).text);
    assertNull(desk.pending(b));
  }

  @Test public void recheckTargetAndTimeOnManualFollowUp() {
    Plan read=session.prepare(a,Tool.READ,"",0);
    session.authorize(read,1);
    session.run(read,2);
    assertSame(a,session.takePreview(read,3));
    assertNull(session.takePreview(read,4));
    Plan next=session.prepare(a,Tool.READ,"",3002);
    session.authorize(next,3003);
    session.run(next,3004);
    assertNull(session.takePreview(next,3002 + AgentSession.TTL));
    Plan send=session.prepare(a,Tool.SEND,"示例",6004);
    session.authorize(send,6005);
    session.run(send,6006);
    desk.replace(Arrays.asList(a,b,g),2);
    desk.replace(Arrays.asList(a,b,g),1);
    assertThrows(IllegalArgumentException.class, () -> session.prepareDraft(send,6010));
    assertFalse(desk.hasDrafts());
  }

  @Test public void oldConsoleAndReusedPlanNumberCannotRestoreGrant() {
    Plan old=draft(0);
    assertTrue(session.authorize(old,1));
    AgentSession replacement=new AgentSession(desk,1);
    Plan next=replacement.prepare(a,Tool.DRAFT,"other",2);
    assertEquals(old.id,next.id);
    assertFalse(replacement.authorize(old,3));
    assertTrue(session.run(old,4).contains("未执行"));
    assertTrue(session.replay().isEmpty());
    session.close();
    denied(a,Tool.DRAFT,"old");
    assertTrue(replacement.authorize(next,5));
    replacement.run(old,6);
    assertTrue(replacement.run(next,7).contains("已保存"));
    assertEquals("other",desk.pending(a).text);
  }

  @Test public void writesWithUncertainOutcomeCannotBeRetriedOnReconstruction() {
    final Map<String,byte[]> records=new HashMap<>();
    DraftBook.Storage storage=new DraftBook.Storage() {
      public byte[] read(String key) { return records.get(key); }
      public void remove(String key) { records.remove(key); }
      public void write(String key,byte[] bytes) throws java.io.IOException {
        records.put(key,bytes);
        throw new java.io.IOException("deliberate failure after storage commit");
      }
    };
    Desk first=new Desk(settings,new DraftBook(storage,() -> 1000));
    first.replace(Arrays.asList(a,b));
    AgentSession before=new AgentSession(first,1);
    Plan p=before.prepare(a,Tool.DRAFT,"一次",0);
    assertTrue(before.authorize(p,1));
    assertTrue(before.run(p,2).contains("保存结果未确认，请先重启应用"));
    assertTrue(before.run(p,3).contains("失效"));
    assertTrue(before.audit().contains("保存失败"));
    assertFalse(before.audit().contains("deliberate"));
    before.close();
    first.release();
    Desk restarted=new Desk(settings,new DraftBook(storage,() -> 2000));
    restarted.replace(Arrays.asList(a,b));
    AgentSession after=new AgentSession(restarted,1);
    assertFalse(after.authorize(p,10));
    assertTrue(after.run(p,11).contains("失效"));
    assertTrue(after.replay().isEmpty());
    assertEquals("一次",restarted.pending(a).text);
    assertNull(restarted.pending(b));
    assertFalse(after.allowed(a,Tool.DRAFT));
    assertEquals(1,records.size());
  }

  @Test public void eventHistoryIsBoundedAndCannotIncludeUserControlledLabels() {
    Desk.Chat c=new Desk.Chat(1,0,65537,789,"hiddenAccount","hiddenTitle","hiddenPreview",1,0,false,false,1,true);
    desk.replace(Collections.singletonList(c));
    for (int i=0; i<10; i++) {
      Plan p=session.prepare(c,Tool.SEARCH,"hiddenQuery",3000*i);
      assertTrue(session.authorize(p,3000*i));
      session.run(p,3000*i);
    }
    assertEquals(25,session.audit().split("\n\n").length);
    assertEquals(3,session.replay().size());
    for (String secret : new String[]{"hidden", "65537","789"}) {
      assertFalse(session.audit().contains(secret));
      assertFalse(session.replay().toString().contains(secret));
    }
    session.replay().clear();
    assertEquals(3,session.replay().size());
  }

  @Test public void timeReversalAfterGrantAndMalformedInputAreRejected() {
    Plan p=draft(10);
    assertTrue(session.authorize(p,30));
    assertTrue(session.run(p,20).contains("未执行"));
    assertFalse(desk.hasDrafts());
    denied(a,Tool.SEND,"\0prefix");
    denied(a,Tool.SEND,"suffix\u0085");
    denied(a,Tool.SEND,"broken\ud800");
    denied(a,Tool.SEND,String.join("", Collections.nCopies(513,"a")));
    assertNotNull(session.prepare(a,Tool.SEND,"测试🌟",40));
    Plan profile=session.prepare(a,Tool.BIO,"模拟资料",41);
    assertNull(profile.target);
    assertFalse(profile.summary().contains("team"));
    assertTrue(session.authorize(profile,42));
    session.run(profile,41+AgentSession.TTL);
    assertTrue(session.audit().contains("已过期"));
  }
}
