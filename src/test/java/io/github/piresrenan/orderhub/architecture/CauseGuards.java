package io.github.piresrenan.orderhub.architecture;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.lang.model.element.Name;

import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.util.TreeScanner;

/**
 * Finds the {@code catch} blocks that lose a database or unavailability failure (#72): the ones that throw something
 * else without passing the caught exception on, and the ones that throw nothing.
 */
final class CauseGuards {

    private static final List<String> FRAMEWORK_TYPES = List.of("DataAccessException", "DuplicateKeyException",
            "DataIntegrityViolationException", "TransactionException", "SQLException");
    private static final List<String> OWN_SUFFIXES =
            List.of("PersistenceException", "TechnicalException", "UnavailableException");

    private CauseGuards() {
    }

    /**
     * One {@code catch} that loses its cause.
     *
     * @param className simple name of the top-level class
     * @param type      caught type, as written
     * @param line      line of the {@code catch}
     */
    record Lost(String className, String type, long line) {
    }

    static List<Lost> read(Path sourceRoot) throws IOException {
        return readFiles(SqlTextReader.sources(sourceRoot));
    }

    static List<Lost> readFiles(List<Path> files) throws IOException {
        var found = new ArrayList<Lost>();
        SqlTextReader.parse(files, (unit, trees) -> {
            for (var type : unit.getTypeDecls()) {
                if (type instanceof ClassTree top) {
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitCatch(CatchTree handler, Void unused) {
                            var caught = handler.getParameter();
                            if (!passesOn(handler, caught.getName())) {
                                var line = unit.getLineMap()
                                        .getLineNumber(trees.getSourcePositions().getStartPosition(unit, handler));
                                for (var name : watched(caught.getType())) {
                                    found.add(new Lost(top.getSimpleName().toString(), name, line));
                                }
                            }
                            return super.visitCatch(handler, unused);
                        }
                    }.scan(top, null);
                }
            }
        });
        return found;
    }

    private static List<String> watched(Tree type) {
        var types = type instanceof UnionTypeTree union ? union.getTypeAlternatives() : List.of(type);
        return types.stream().map(tree -> {
            var text = tree.toString();
            return text.substring(text.lastIndexOf('.') + 1);
        }).filter(name -> FRAMEWORK_TYPES.contains(name) || OWN_SUFFIXES.stream().anyMatch(name::endsWith)).toList();
    }

    /** True when the block throws, and every throw carries the caught exception itself. */
    private static boolean passesOn(CatchTree handler, Name caught) {
        var throwsSeen = new ArrayList<Boolean>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitThrow(ThrowTree thrown, Void unused) {
                throwsSeen.add(carries(thrown.getExpression(), caught));
                return null;
            }
        }.scan(handler.getBlock(), null);
        return !throwsSeen.isEmpty() && !throwsSeen.contains(false);
    }

    /** The exception itself must be used: reading something from it, such as its message, does not count. */
    private static boolean carries(Tree expression, Name caught) {
        var found = new boolean[1];
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree identifier, Void unused) {
                found[0] |= identifier.getName().contentEquals(caught);
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree select, Void unused) {
                return select.getExpression() instanceof IdentifierTree ? null : super.visitMemberSelect(select, unused);
            }
        }.scan(expression, null);
        return found[0];
    }
}
