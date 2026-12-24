package io.github.piresrenan.orderhub.architecture;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/**
 * Reads the SQL texts of production sources with the JDK compiler API (#78).
 *
 * <p>The reader parses the sources without compiling them. A SQL text is a string literal, a text block or a
 * concatenation whose parts are literals or constants of the same file. A part that is not a constant, such as a
 * table name passed as an argument, becomes {@link #UNKNOWN} so the rest of the statement can still be checked.</p>
 */
final class SqlTextReader {

    /** Stands for a part of a statement that is not a compile-time constant. */
    static final String UNKNOWN = "{?}";

    private static final Pattern SQL_START =
            Pattern.compile("^\\s*(select|insert|update|delete|with|lock|merge|truncate)\\b", Pattern.CASE_INSENSITIVE);

    private SqlTextReader() {
    }

    /**
     * One SQL text found in a source file.
     *
     * @param className simple name of the top-level class that contains the text
     * @param line      line of the first part of the text
     * @param text      the text, with {@link #UNKNOWN} in place of non-constant parts
     */
    record SqlText(String className, long line, String text) {
    }

    /**
     * Reads every SQL text under a source root.
     *
     * @param sourceRoot directory with Java sources
     * @return the SQL texts, in file order
     * @throws IOException when a source cannot be read
     */
    static List<SqlText> read(Path sourceRoot) throws IOException {
        return readFiles(sources(sourceRoot));
    }

    /** The Java sources under a root, in path order. */
    static List<Path> sources(Path sourceRoot) throws IOException {
        try (var walk = Files.walk(sourceRoot)) {
            return walk.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }

    /**
     * Reads the SQL texts of the given sources.
     *
     * @param files Java source files
     * @return the SQL texts, in file order
     * @throws IOException when a source cannot be parsed
     */
    static List<SqlText> readFiles(List<Path> files) throws IOException {
        var found = new ArrayList<SqlText>();
        parse(files, (unit, trees) -> scan(unit, trees, found));
        return found;
    }

    /**
     * Parses sources without compiling them and hands each one to the reader of the caller.
     *
     * @param files  Java source files
     * @param reader receives every parsed source
     * @throws IOException when a source cannot be parsed
     */
    static void parse(List<Path> files, BiConsumer<CompilationUnitTree, Trees> reader) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, manager, null, List.of("-proc:none"), null,
                    manager.getJavaFileObjectsFromPaths(files));
            var trees = Trees.instance(task);
            for (var unit : task.parse()) {
                reader.accept(unit, trees);
            }
        }
    }

    private static void scan(CompilationUnitTree unit, Trees trees, List<SqlText> found) {
        var constants = new HashMap<String, String>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree variable, Void unused) {
                var init = variable.getInitializer();
                if (init != null && variable.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.FINAL)) {
                    var value = value(init, constants);
                    if (value != null && !value.contains(UNKNOWN)) {
                        constants.put(variable.getName().toString(), value);
                    }
                }
                return super.visitVariable(variable, unused);
            }
        }.scan(unit, null);
        for (var type : unit.getTypeDecls()) {
            if (type instanceof ClassTree top) {
                var className = top.getSimpleName().toString();
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void scan(Tree tree, Void unused) {
                        if (tree instanceof ExpressionTree expression && isRoot(expression)) {
                            var text = value(expression, constants);
                            if (text != null && SQL_START.matcher(text).find()) {
                                var position = trees.getSourcePositions().getStartPosition(unit, tree);
                                found.add(new SqlText(className, unit.getLineMap().getLineNumber(position), text));
                                return null;
                            }
                        }
                        return super.scan(tree, unused);
                    }
                }.scan(top, null);
            }
        }
    }

    private static boolean isRoot(ExpressionTree tree) {
        return tree instanceof LiteralTree || tree instanceof BinaryTree;
    }

    /** Folds an expression into a string, or returns null when it holds no string constant at all. */
    private static String value(ExpressionTree tree, Map<String, String> constants) {
        if (tree instanceof LiteralTree literal) {
            return literal.getValue() instanceof String text ? text : null;
        }
        if (tree instanceof ParenthesizedTree parenthesized) {
            return value(parenthesized.getExpression(), constants);
        }
        if (tree instanceof IdentifierTree identifier) {
            return constants.get(identifier.getName().toString());
        }
        if (tree instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS) {
            var left = value(binary.getLeftOperand(), constants);
            var right = value(binary.getRightOperand(), constants);
            if (left == null && right == null) {
                return null;
            }
            return (left == null ? UNKNOWN : left) + (right == null ? UNKNOWN : right);
        }
        if (tree instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree select
                && List.of("formatted", "stripIndent", "strip", "trim").contains(select.getIdentifier().toString())) {
            return value(select.getExpression(), constants);
        }
        return null;
    }

    /**
     * Reads the SQL text of one file's contents, for tests of the checks themselves.
     *
     * @param directory directory that receives the temporary source
     * @param className simple class name
     * @param body      class body
     * @return the SQL texts found
     * @throws IOException when the source cannot be written or parsed
     */
    static List<SqlText> readSource(Path directory, String className, String body) throws IOException {
        var file = directory.resolve(className + ".java");
        Files.writeString(file, "class " + className + " {\n" + body + "\n}\n", StandardCharsets.UTF_8);
        return readFiles(List.of(file));
    }
}
