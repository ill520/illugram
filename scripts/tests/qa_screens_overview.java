// SPDX-License-Identifier: GPL-2.0-or-later
// JDK 17 单文件程序。按清单逐张解码并等比缩放，保留超出一屏的完整设置组。
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;

class Overview {
    static BufferedImage read(Path path, int width, int density) throws IOException {
        BufferedImage image = ImageIO.read(path.toFile());
        if (image == null || image.getWidth() != width * density || image.getHeight() < 680 * density)
            throw new IOException("无法解码或画幅错误 " + path.getFileName());
        // 跳过合成标识，防止仅有标题的空图混进报告。
        int first = image.getRGB(0, 64 * density), points = 0;
        for (int y = 64 * density; y < 148 * density; y += density) {
            for (int x = 0; x < image.getWidth(); x += density)
                if (image.getRGB(x, y) != first) points++;
        }
        if (points < 100) throw new IOException("未绘制页面 " + path.getFileName());
        return image;
    }

    static void text(Graphics2D g, int size, String text, int x, int y) {
        g.setFont(new Font("Dialog", Font.BOLD, size));
        if (g.getFont().canDisplayUpTo(text) != -1)
            throw new IllegalStateException("缺少中文字体，无法生成带标签总览");
        g.drawString(text, x, y);
    }

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args[0]);
        List<String> lines = Files.readAllLines(root.resolve("matrix.tsv"));
        int columns = 8, tw = 212, th = 336, left = 190, top = 106;
        int rows = (lines.size() - 1) / columns;
        if (rows <= 0 || lines.size() != 1 + rows * columns) throw new IOException("矩阵不完整");
        BufferedImage sheet = new BufferedImage(left + tw * columns, top + th * rows, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xe4edf3));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setColor(new Color(0x162e43));
        text(g, 30, "illugram    /    Android 界面验收     ·     合成数据", 20, 43);
        text(g, 18, "00–10   宿主设置行与开关，合成容器。大字为系统 1.45 倍，原行仍用固定字号。", 20, 81);
        text(g, 18, "11–16   真实筛选逻辑，Java2D 排版示意。未登录，未验证手势。", 1020, 81);
        for (int i = 0; i < rows * columns; i++) {
            String[] fields = lines.get(i + 1).split("\t");
            int x = left + (i % columns) * tw, y = top + (i / columns) * th;
            if (i % columns == 0) {
                g.setColor(new Color(i / columns < 11 ? 0x165475 : 0x11675b));
                text(g, 20, fields[0], 20, y + 52);
                text(g, 19, fields[1], 20, y + 85);
            }
            g.setColor(new Color(0x344f63));
            text(g, 16, fields[2], x, y + 16);
            BufferedImage img = read(root.resolve("frames").resolve(fields[5]),
                Integer.parseInt(fields[3]), Integer.parseInt(fields[4]));
            double factor = Math.min((tw - 14.0) / img.getWidth(), (th - 38.0) / img.getHeight());
            g.drawImage(img, x, y + 25, (int) (img.getWidth() * factor), (int) (img.getHeight() * factor), null);
            img.flush();
        }
        g.dispose();
        if (!ImageIO.write(sheet, "png", root.resolve("overview.png").toFile()))
            throw new IOException("无法写入 PNG");
    }
}
