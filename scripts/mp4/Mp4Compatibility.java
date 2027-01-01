// SPDX-License-Identifier: GPL-3.0-or-later
// Run once per library, each in an otherwise isolated JDK. All media are invented by FFmpeg.
import com.coremedia.iso.IsoFile;
import com.coremedia.iso.boxes.MovieBox;
import com.coremedia.iso.boxes.MovieHeaderBox;
import com.coremedia.iso.boxes.SampleSizeBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.TrackHeaderBox;
import com.googlecode.mp4parser.Version;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

public final class Mp4Compatibility {
  private static int checks;
  private static void check(boolean ok, String what) {
    if (!ok) throw new AssertionError(what);
    checks++;
  }

  private static void checkMovie(Path input, int expected, Path output) throws Exception {
    try (IsoFile iso = new IsoFile(input.toString())) {
      MovieBox movie = iso.getMovieBox();
      check(movie != null && movie.getTrackCount() == expected, "track count");
      MovieHeaderBox header = movie.getMovieHeaderBox();
      check(!header.isParsed(), "movie header is initially lazy");
      check("mvhd".equals(header.getType()) && header.getSize() > 8 && !header.isParsed(),
          "structural metadata must not parse data");
      long scale = header.getTimescale();
      check(header.isParsed() && scale > 0, "header parsed on getTimescale");
      check(header.getDuration() > 0 && scale == header.getTimescale(), "repeated access");
      System.out.println(input.getFileName() + " " + header.getDuration() + "/" + scale);
      int index = 0;
      for (TrackBox track : movie.getBoxes(TrackBox.class)) {
        TrackHeaderBox tk = track.getTrackHeaderBox();
        check(!tk.isParsed(), "track is initially lazy");
        if (output != null) {
          tk.setLayer(7 + index);
          check(tk.isParsed(), "setter must retain existing data");
        }
        check(tk.getLayer() == 7 + index && tk.getTrackId() > 0, "persist modified layer and original ID");
        String kind = track.getMediaBox().getHandlerBox().getHandlerType();
        SampleSizeBox sizes = track.getSampleTableBox().getSampleSizeBox();
        check(!sizes.isParsed(), "sample sizes initially lazy");
        long samples = sizes.getSampleCount();
        check(samples > 0 && sizes.isParsed() && sizes.getSampleSizeAtIndex(0) > 0, "sample data");
        check(track.getSampleTableBox().getChunkOffsetBox().getChunkOffsets().length > 0, "chunk index");
        System.out.println(tk.getTrackId() + " " + kind + " " + tk.getWidth() + "x" + tk.getHeight()
            + " samples=" + samples + " layer=" + tk.getLayer());
        if ("vide".equals(kind)) {
          check(tk.getWidth() == 160 && tk.getHeight() == 90 && samples == 12, "video dimensions");
        } else check("soun".equals(kind) && samples > 10, "audio");
        index++;
      }
      System.out.println(Arrays.toString(movie.getTrackNumbers()));
      if (output != null) {
        try (FileChannel channel = FileChannel.open(output, StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE)) {
          iso.getBox(channel);
          check(channel.position() == iso.getSize(), "output size");
        }
      }
    }
  }

  public static void main(String[] args) throws Exception {
    check("isoparser-1.0.6".equals(Version.VERSION), "version resource");
    Path inputs = Path.of(args[0]);
    Path out = Path.of(args[1]);
    for (String name : new String[]{"movie.mp4", "fast.mp4", "video.mp4", "sound.m4a"}) {
      int expected = name.equals("movie.mp4") || name.equals("fast.mp4") ? 2 : 1;
      checkMovie(inputs.resolve(name), expected, out.resolve(name));
      checkMovie(out.resolve(name), expected, null);
    }
    System.out.println("PASS " + checks + " checks over four files and four round trips");
  }
}
