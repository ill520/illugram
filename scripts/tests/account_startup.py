# SPDX-License-Identifier: GPL-2.0-or-later
"""比较固定 50 槽与动态表的目录遍历。只生成合成偏好，输出中位耗时和线程新增分配。"""
from pathlib import Path
import subprocess
import tempfile

from mercury_sources import jdk_bin
from test_account_routes import added_class


PROBE = r"""
package org.telegram.messenger;
import java.util.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;

class Startup {
    static volatile Object hold;
    static int read;
    static byte[] readConfig(Path root, int slot) throws Exception {
        read++;
        Path file = root.resolve(slot == 0 ? "userconfing.xml" : "userconfig" + slot + ".xml");
        return Files.exists(file) ? Files.readAllBytes(file) : new byte[0];
    }
    static int load(Path root, boolean dynamic) throws Exception {
        read = 0;
        int restored = 0;
        if (dynamic) {
            AccountSlots<byte[]> configs = new AccountSlots<>(null);
            for (int slot : AccountSlots.discover(root.toFile().list())) {
                byte[] data = readConfig(root, slot);
                configs.put(slot, data);
                if (data.length != 0) restored++;
            }
            hold = configs;
        } else {
            byte[][] configs = new byte[50][];
            for (int slot = 0; slot < configs.length; slot++) {
                configs[slot] = readConfig(root, slot);
                if (configs[slot].length != 0) restored++;
            }
            hold = configs;
        }
        return restored;
    }
    public static void main(String[] args) throws Exception {
        var bean = (com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().getId();
        for (int count : new int[]{8,9,50,51,200}) {
            Path root = Files.createDirectory(Path.of(args[0], "n"+count));
            for (int i=0; i<count; ++i) Files.writeString(root.resolve(i == 0 ? "userconfing.xml" : "userconfig"+i+".xml"),
                "<map><long name='synthetic' value='"+i+"'/></map>");
            long[][] times = new long[2][51], bytes = new long[2][51];
            for (int r=-15; r<51; ++r) {
                for (int k=0; k<2; ++k) {
                    int v=(r+k)&1;
                    long before=bean.getThreadAllocatedBytes(tid), start=System.nanoTime();
                    int restored=load(root,v==1);
                    long elapsed=System.nanoTime()-start, allocated=bean.getThreadAllocatedBytes(tid)-before;
                    assert restored==(v==1 ? count : Math.min(50,count));
                    assert read==(v==1 ? count : 50);
                    if (r>=0) {times[v][r]=elapsed; bytes[v][r]=allocated;}
                }
            }
            for(int v=0;v<2;v++) {
                Arrays.sort(times[v]); Arrays.sort(bytes[v]);
                System.out.printf(Locale.ROOT,"%d %s 恢复%d %.3f毫秒 分配%d字节%n",count,
                    v==0?"旧":"新",v==0?Math.min(50,count):count,times[v][25]/1e6,bytes[v][25]);
            }
        }
    }
}
"""


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        src = root / "Startup.java"
        src.write_text(PROBE)
        slots = root / "AccountSlots.java"
        slots.write_text(added_class("messenger/AccountSlots"))
        subprocess.run([jdk_bin() / "javac", "-d", root, src, slots], check=True)
        subprocess.run([jdk_bin() / "java", "-ea", "-cp", root, "org.telegram.messenger.Startup", root], check=True)
