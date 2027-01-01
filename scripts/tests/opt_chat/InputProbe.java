// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.ui;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import com.google.gson.internal.UnsafeAllocator;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.EditTextCaption;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public class InputProbe {
    private UserConfig account;
    private Chat chat;
    @Before public void setup() throws Exception {
        new it.belloworld.mercurygram.ModulesHostTest().context();
        ApplicationLoader.applicationHandler = new android.os.Handler(Looper.getMainLooper());
        UserConfig.selectedAccount = 0;
        account = UserConfig.getInstance(0);
        owner(17);
        account.mg.disableLinkPreviews = false;
        chat = UnsafeAllocator.INSTANCE.newInstance(Chat.class);
        chat.network = UnsafeAllocator.INSTANCE.newInstance(Offline.class);
        chat.messages = UnsafeAllocator.INSTANCE.newInstance(MessagesController.class);
    }
    private void owner(long id) {
        TLRPC.User user = new TLRPC.TL_user();
        user.id = id;
        setField(account, "currentUser", user);
    }
    public static class Offline extends ConnectionsManager {
        Offline() { super(0); }
        volatile int calls;
        Runnable reply;
        @Override public <T extends TLObject> int sendRequestTyped(TLMethod<T> method, Executor ignored,
                Utilities.Callback2<T, TLRPC.TL_error> completion) {
            if (!(method instanceof TL_account.getWebPagePreview)) throw new AssertionError("意外请求");
            reply = () -> {
                TL_account.webPagePreview preview = new TL_account.webPagePreview();
                preview.media = new TLRPC.TL_messageMediaWebPage();
                preview.media.webpage = new TLRPC.TL_webPage();
                completion.run((T)preview,null);
            };
            return ++calls;
        }
        @Override public void bindRequestToGuid(int token, int guid) {}
        @Override public void cancelRequest(int token, boolean notify) {}
    }
    public static class Chat extends ChatActivity {
        Chat() { super(new Bundle()); }
        Offline network;
        MessagesController messages;
        int clears;
        @Override public ConnectionsManager getConnectionsManager() { return network; }
        @Override public MessagesController getMessagesController() { return messages; }
        @Override public void fallbackFieldPanel() { clears++; }
        @Override public void showFieldPanelForWebPage(boolean show, TLRPC.WebPage page, boolean cancel) { clears++; }
    }
    private void queue(Runnable change) throws Exception {
        CountDownLatch release = new CountDownLatch(1), done = new CountDownLatch(1);
        assertTrue(Utilities.searchQueue.postRunnable(() -> {
            try { if (!release.await(6, TimeUnit.SECONDS)) throw new AssertionError("等待超时"); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        }));
        try {
            chat.searchLinks("https://example.org/test", false);
            change.run();
        } finally { release.countDown(); }
        assertTrue(Utilities.searchQueue.postRunnable(done::countDown));
        assertTrue(done.await(8, TimeUnit.SECONDS));
    }
    @Test public void queuedToggle() throws Exception {
        queue(() -> account.mg.disableLinkPreviews = true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("排队后禁止",0,chat.network.calls);
    }
    @Test public void queuedOwner() throws Exception {
        queue(() -> owner(23));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("排队后换人",0,chat.network.calls);
    }
    private void reply(Runnable change,int expected) throws Exception {
        queue(() -> {});
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1,chat.network.calls);
        change.run();
        chat.network.reply.run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("旧结果触碰面板",expected,chat.clears);
        assertEquals("旧结果写入缓存",expected,((java.util.Map<?,?>)getField(chat,"lastLinkPreviewResults")).size());
    }
    @Test public void pendingToggle() throws Exception { reply(() -> account.mg.disableLinkPreviews=true,0); }
    @Test public void pendingOwner() throws Exception { reply(() -> owner(23),0); }
    @Test public void allowedResponse() throws Exception { reply(() -> {},1); }
    @Test public void selectedWhileQueued() throws Exception {
        queue(() -> UserConfig.selectedAccount = 1);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("排队后只切换前台",0,chat.network.calls);
    }
    @Test public void selectedWhilePending() throws Exception { reply(() -> UserConfig.selectedAccount=1,0); }
    @Test public void retrySameLink() throws Exception {
        reply(() -> account.mg.disableLinkPreviews=true,0);
        assertEquals("已完成任务不保留请求编号",0,(int)getField(chat,"linkSearchRequestId"));
        assertNull("禁用时丢弃的结果不得阻止重试",getField(chat,"foundUrls"));
        account.mg.disableLinkPreviews=false;
        queue(() -> {});
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("重新允许后同链接应再次请求",2,chat.network.calls);
    }
    private ChatActivityEnterView field() throws Exception {
        ChatActivityEnterView view = UnsafeAllocator.INSTANCE.newInstance(ChatActivityEnterView.class);
        FrameLayout base = new FrameLayout(ApplicationLoader.applicationContext);
        for (Class<?> c=FrameLayout.class; c!=Object.class; c=c.getSuperclass()) {
            for (Field f:c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                f.set(view, f.get(base));
            }
        }
        // 复制平台布局后，Robolectric 也要把 addView 等操作派发回同一个输入框。
        Object shadow = org.robolectric.shadow.api.Shadow.extract(view);
        for (Class<?> c=shadow.getClass(); c!=Object.class; c=c.getSuperclass()) {
            for (Field f:c.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && f.getType().isInstance(view)) {
                f.setAccessible(true);
                if (f.get(shadow)==base) f.set(shadow,view);
            }
        }
        View child = new View(ApplicationLoader.applicationContext);
        child.setTag("synthetic-child");
        view.addView(child);
        assertSame("平台控件未绑定",child,view.findViewWithTag("synthetic-child"));
        view.removeView(child);
        view.messageEditText = new EditTextCaption(ApplicationLoader.applicationContext,null);
        view.messageEditText.setText("字🙂");
        setField(view, "currentLimit", 4096);
        return view;
    }
    @Test public void resumeCounter() throws Exception {
        ChatActivityEnterView view = field();
        for (boolean enabled:new boolean[]{false,true,false}) {
            account.mg.showCharCounter=enabled;
            view.onResume();
            View number=view.findViewWithTag("mg_char_counter");
            assertEquals("原有输入未刷新",enabled,number!=null && number.getVisibility()==View.VISIBLE);
            if (enabled) assertEquals(2,(int)getField(number,"currentNumber"));
            assertEquals("字🙂",view.messageEditText.getText().toString());
        }
    }

    @Test public void disabledFromStart() throws Exception {
        account.mg.disableLinkPreviews = true;
        queue(() -> {});
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0,chat.network.calls);
        account.mg.disableLinkPreviews = false;
        queue(() -> {});
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1,chat.network.calls);
    }

    @Test public void cachedReplyAfterToggle() throws Exception {
        java.util.HashMap<String,TLRPC.WebPage> cached = new java.util.HashMap<>();
        cached.put("https://example.org/test",new TLRPC.TL_webPage());
        setField(chat,"lastLinkPreviewResults",cached);
        queue(() -> {});
        assertEquals(0,chat.network.calls);
        account.mg.disableLinkPreviews = true;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0,chat.clears);
    }

    @Test public void resumeLimitAndEmpty() throws Exception {
        ChatActivityEnterView view = field();
        account.mg.showCharCounter = true;
        int[] changes = {0};
        view.messageEditText.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(android.text.Editable value) { changes[0]++; }
        });
        for (boolean live:new boolean[]{false,true}) {
            setField(view,"isLiveComment",live);
            for(int extra:new int[]{1,0}) {
                setField(view,"currentLimit",2+(live?5:100)+extra);
                view.onResume();
                View number=view.findViewWithTag("mg_char_counter");
                assertNotNull("应在余量阈值外创建计数控件",number);
                assertEquals(extra==1?View.VISIBLE:View.GONE,number.getVisibility());
                assertEquals(0,changes[0]);
                assertEquals("字🙂",view.messageEditText.getText().toString());
            }
        }
        view.messageEditText.setText("");
        setField(view,"currentLimit",4096);
        view.onResume();
        assertEquals(View.GONE,view.findViewWithTag("mg_char_counter").getVisibility());
    }
}
