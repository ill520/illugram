# SPDX-License-Identifier: GPL-2.0-or-later
"""真实构造、断点存取与清理片段，合成大文件，内存偏好表，零传输。"""
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


def part(src, begin, end):
    start = src.index(begin)
    return src[start:src.index(end, start)]


def program(src):
    assert src.count('getSharedPreferences("uploadinfo", Activity.MODE_PRIVATE)') == 2
    read = part(src, '                fileKey = ', '                if (rewrite) {')
    # Exercise the large-file resume path. A small-file read would be a test failure.
    small = part(read, '                                    for (int b = 0;', '                                } else {\n                                    stream.seek')
    read = read.replace(small, 'throw new AssertionError();\n')
    offset = part(src[src.rindex('lastSavedPartNum++;'):], 'if (', '                        } else {')
    return (PROBE.replace('@CTOR@', part(src, 'public FileUploadOperation(', 'public long getTotalFileSize'))
            .replace('@READ@', read)
            .replace('@SAVE@', part(src,'private void storeFileUploadInfo()', 'private void calcTotalPartsCount'))
            .replace('@OFFSET@', offset)
            .replace('@CLEAN@', part(src, 'private void cleanup()', '        try {').split('        }\n',1)[1]))


class OwnerTest(unittest.TestCase):
    def test_upload_resume_owner(self):
        tools = runpy.run_path(str(Path(__file__).with_name('mercury_sources.py')))
        layers = tools['LAYERS']
        for name in ('b8-upload', 'b8-upload-owner'):
            if name not in layers['CORE']:
                layers['CORE'] += (name,)
        src, = tools['patched_sources']('TMessagesProj/src/main/java/org/telegram/messenger/FileUploadOperation.java')
        with tempfile.TemporaryDirectory() as folder:
            run(program(src), Path(folder), tools['jdk_bin']())


def run(code, folder, jdk):
    file = folder / 'FileUploadOperation.java'
    file.write_text(code, encoding='utf-8')
    subprocess.run([jdk / 'javac', '--release', '17', '-proc:none', '-encoding', 'UTF-8',
                    '-cp', folder, '-d', folder, file], check=True, timeout=20)
    subprocess.run([jdk / 'java', '-ea', '-cp', folder, 'FileUploadOperation'], check=True, timeout=10)


PROBE = """
import java.util.*;
class FileUploadOperation {
    static long owner;
    static boolean test;
    static class UserConfig {
        static UserConfig getInstance(int a) { return new UserConfig(); }
        long getClientUserId() { return owner; }
    }
    static class ConnectionsManager {
        static ConnectionsManager getInstance(int a) { return new ConnectionsManager(); }
        boolean isTestBackend() { return test; }
    }
    static class Utilities {
        static String MD5(String s) {
            try { return bytesToHex(java.security.MessageDigest.getInstance("MD5").digest(
                    s.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
            catch (Exception e) { throw new AssertionError(e); }
        }
        static String bytesToHex(byte[] b) { return HexFormat.of().formatHex(b); }
        static byte[] hexToBytes(String h) { return HexFormat.of().parseHex(h); }
    }
    static class SharedPreferences {
        Map<String,Object> map = new HashMap<>();
        long getLong(String k,long d) { return (long)map.getOrDefault(k,d); }
        int getInt(String k,int d) { return (int)map.getOrDefault(k,d); }
        String getString(String k,String d) { return (String)map.getOrDefault(k,d); }
        Editor edit() { return new Editor(); }
        class Editor {
            Editor remove(String k) { map.remove(k); return this; }
            void putInt(String k,int n) { map.put(k,n); }
            void putLong(String k,long n) { map.put(k,n); }
            void putString(String k,String s) { map.put(k,s); }
            void commit() {}
        }
    }
    static SharedPreferences preferences = new SharedPreferences();
    int currentAccount,currentType,uploadStartTime,currentPartNum,uploadChunkSize=131072,saveInfoTimes;
    boolean isEncrypted,uploadFirstPartLater,nextPartFirst,isBigFile=true;
    long estimatedSize,totalFileSize=32L<<20,currentFileId,readBytesCount;
    String uploadingFilePath,fileKey,resumeScope;
    byte[] key=new byte[32],iv=new byte[32],ivChange=new byte[32];
    static class Stream { long pos; void seek(long p) { pos=p; } }
    Stream stream=new Stream();
    @CTOR@
    @SAVE@
    void save(long id,long offsetToSave) {
        currentFileId=id;
        storeFileUploadInfo();
        byte[] ivToSave=ivChange;
        @OFFSET@
    }
    void clean() { @CLEAN@ }
    void start() {
        @READ@
    }
    static FileUploadOperation open(int slot,long self,boolean backend,boolean enc) {
        owner=self; test=backend;
        var op=new FileUploadOperation(slot, "synthetic.bin", enc, 0, 0);
        op.start();
        return op;
    }
    static void fresh(FileUploadOperation op) {
        assert op.stream.pos==0 && op.readBytesCount==0 && op.currentFileId==0 :
            "slot=" + op.currentAccount + " id=" + op.currentFileId + " offset=" + op.stream.pos;
    }
    public static void main(String[] args) {
        for (boolean encrypted : new boolean[]{false,true}) {
            preferences.map.clear();
            var a=open(0,101,false,encrypted);
            a.save(17,1L<<20);
            var same=open(0,101,false,encrypted);
            assert same.stream.pos==(1L<<20) && same.currentFileId==17 && same.currentPartNum==8;
            var b=open(1,202,false,encrypted);
            fresh(b);
            fresh(open(0,202,false,encrypted));
            fresh(open(0,101,true,encrypted));
            fresh(open(1,101,false,encrypted));
            fresh(open(0,101,false,!encrypted));
            b.save(23,2L<<20);
            assert open(1,202,false,encrypted).stream.pos==(2L<<20);
            b.clean();
            assert open(0,101,false,encrypted).stream.pos==(1L<<20);
            var saved=new HashMap<>(preferences.map);
            var unknown=open(0,0,false,encrypted);
            unknown.save(99,3L<<20); unknown.clean();
            assert saved.equals(preferences.map);
            a.clean();
            assert preferences.map.isEmpty();
            a.fileKey=Utilities.MD5("synthetic.bin"+(encrypted?"enc":""));
            a.save(31,4L<<20);
            saved=new HashMap<>(preferences.map);
            var newer=open(0,101,false,encrypted);
            fresh(newer); newer.clean();
            assert saved.equals(preferences.map);
        }
    }
}
"""

if __name__ == '__main__':
    unittest.main()
