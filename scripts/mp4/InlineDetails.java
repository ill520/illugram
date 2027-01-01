// SPDX-License-Identifier: GPL-3.0-or-later
// Build tool only. Generate direct calls from the application's licensed Java source.
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.lang.model.element.*;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.*;

public final class InlineDetails {
  private final Set<String> entries;
  private final Trees trees;
  private final Elements elements;
  private final Types types;
  private int files;

  private InlineDetails(JavacTask compiler, Set<String> entries) {
    this.entries = entries;
    trees = Trees.instance(compiler);
    elements = compiler.getElements();
    types = compiler.getTypes();
  }

  private String internal(TypeElement type) {
    return elements.getBinaryName(type).toString().replace('.', '/');
  }

  private String describe(TypeMirror type) {
    var erased = types.erasure(type);
    return switch (erased.getKind()) {
      case ARRAY -> "[" + describe(((ArrayType) erased).getComponentType());
      case DECLARED -> "L" + internal((TypeElement) ((DeclaredType) erased).asElement()) + ";";
      case BOOLEAN -> "Z";
      case INT -> "I";
      case LONG -> "J";
      case DOUBLE -> "D";
      case FLOAT -> "F";
      case BYTE -> "B";
      case SHORT -> "S";
      case CHAR -> "C";
      case VOID -> "V";
      default -> throw new IllegalStateException("Unsupported type " + erased);
    };
  }

  private void rewrite(CompilationUnitTree file) throws IOException {
    Path path = Path.of(file.getSourceFile().toUri());
    String text = Files.readString(path);
    ArrayList<Integer> inserts = new ArrayList<>();
    new TreePathScanner<Void, Void>() {
      @Override public Void visitClass(ClassTree x, Void unused) {
        if (x.getSimpleName().length() == 0) return null;
        return super.visitClass(x, unused);
      }

      @Override public Void visitMethod(MethodTree node, Void unused) {
        if (node.getBody() == null || node.getReturnType() == null) return null;
        ExecutableElement el = (ExecutableElement) trees.getElement(getCurrentPath());
        if (el == null || !el.getModifiers().contains(Modifier.PUBLIC)) return null;
        TypeElement owner = (TypeElement) el.getEnclosingElement();
        StringBuilder key = new StringBuilder(internal(owner)).append('#').append(el.getSimpleName()).append('(');
        for (var parameter : el.getParameters()) key.append(describe(parameter.asType()));
        key.append(')').append(describe(el.getReturnType()));
        if (entries.remove(key.toString())) {
          if (el.getModifiers().contains(Modifier.STATIC)) throw new IllegalStateException("Static target");
          long position = trees.getSourcePositions().getStartPosition(file, node.getBody());
          if (position < 0 || text.charAt((int) position) != '{') throw new IllegalStateException(key.toString());
          inserts.add((int) position + 1);
        }
        return null;
      }
    }.scan(file, null);
    if (inserts.isEmpty()) return;
    files++;
    StringBuilder output = new StringBuilder(text);
    inserts.sort(Comparator.reverseOrder());
    for (int offset : inserts) {
      output.insert(offset, "\n        if (!this.isParsed()) this.parseDetails();");
    }
    output.insert(0, "// Modified by Fluxgram on 2026-12-26. Lazy parsing uses explicit AbstractBox calls.\n");
    Files.writeString(path, output);
  }

  public static void main(String[] args) throws Exception {
    if (args.length != 3) throw new IllegalArgumentException("Expected Java source directory, method list, android.jar");
    Set<String> entries = new TreeSet<>(Files.readAllLines(Path.of(args[1])));
    if (entries.size() != 820) throw new IllegalArgumentException("Expected exactly 820 method descriptors");
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> issues = new DiagnosticCollector<>();
    try (var stream = Files.walk(Path.of(args[0]));
        var files = compiler.getStandardFileManager(issues, Locale.ROOT, StandardCharsets.UTF_8)) {
      var units = files.getJavaFileObjectsFromPaths(stream.filter(s -> s.toString().endsWith(".java")).sorted().toList());
      var flags = List.of("-proc:none", "--release", "8", "-Xlint:none", "-classpath", args[2]);
      JavacTask task = (JavacTask) compiler.getTask(null, files, issues, flags, null, units);
      Iterable<? extends CompilationUnitTree> parsed = task.parse();
      task.analyze();
      var errors = issues.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList();
      if (!errors.isEmpty()) throw new IOException(errors.subList(0, Math.min(6, errors.size())).toString());
      InlineDetails rewrite = new InlineDetails(task, entries);
      for (var file : parsed) rewrite.rewrite(file);
      if (!entries.isEmpty() || rewrite.files != 115) {
        throw new IllegalStateException("Changed " + rewrite.files + " classes. Misses " + entries.stream().limit(8).toList());
      }
      System.out.println("PASS injected a direct lazy-read guard in 820 methods from 115 original Java files");
    }
  }
}
