package com.stonewu.fusion.architecture;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WildcardTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class ArchitectureBoundaryTest {
    private static final String ROOT = "com.stonewu.fusion.";
    private static final String CONTROLLER = "com/stonewu/fusion/controller/";
    private static final String TEAM = CONTROLLER + "team/TeamController.java";
    private static final String TEAM_MAPPER = ROOT + "mapper.team.TeamMemberMapper";
    private static final Set<String> JDBC = Set.of("JdbcTemplate", "NamedParameterJdbcTemplate", "DriverManager");
    private static final Set<String> EXISTING_LAYERS = Set.of("common", "config", "controller", "convert", "dto",
            "entity", "enums", "infrastructure", "mapper", "ops", "repository", "security", "service");
    private static final Pattern MAPPER = Pattern.compile("(.+\\.mapper\\.(?:[a-z_$][\\w$]*\\.)*(?:[A-Z][\\w$]*|\\*))(?:\\..*)?");

    private record Finding(String path, String rule, String symbol) {
    }

    private record Frozen(Finding finding, int limit, String reason, LocalDate reviewDueDate) {
    }

    // legacy-frozen，路径相对 src/main/java。导入和使用分别计数，互不借用额度。
    private static final List<Frozen> LEGACY = List.of(
            new Frozen(new Finding(TEAM, "mapper-import", TEAM_MAPPER), 1,
                    "团队成员查询仍注入持久层对象", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(TEAM, "mapper-use", TEAM_MAPPER), 1,
                    "团队成员查询的构造注入字段", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(TEAM, "mapper-field", TEAM_MAPPER + ".selectCount"), 1,
                    "列表统计沿用成员数量查询", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(CONTROLLER + "editor/EditorController.java", "mapper-import",
                    ROOT + "mapper.production.ProductionEntryMapper.TaskQuery"), 1,
                    "任务筛选沿用 Mapper 内嵌查询类型", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(CONTROLLER + "editor/EditorController.java", "mapper-use",
                    ROOT + "mapper.production.ProductionEntryMapper.TaskQuery"), 1,
                    "编辑器构造旧任务查询参数", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(CONTROLLER + "supervision/phase2b/Phase2bSupervisionController.java",
                    "mapper-import", ROOT + "mapper.supervision.BlindLabelMapper"), 1,
                    "盲标列表沿用 Mapper 内嵌投影", LocalDate.parse("2027-03-31")),
            new Frozen(new Finding(CONTROLLER + "supervision/phase2b/Phase2bSupervisionController.java",
                    "mapper-use", ROOT + "mapper.supervision.BlindLabelMapper.Pending"), 1,
                    "盲标接口返回旧 Pending 投影", LocalDate.parse("2027-03-31")));

    @Test
    void frozenEntriesHaveReviewMetadata() {
        for (var entry : LEGACY) {
            assertFalse(entry.reason().isBlank(), entry.finding()::toString);
            assertNotNull(entry.reviewDueDate(), entry.finding()::toString);
            assertTrue(entry.reviewDueDate().toString().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"),
                    entry.finding()::toString);
        }
    }

    @Test
    void productionBoundaries() throws IOException {
        var violations = scan(Path.of("src/main/java"));
        assertTrue(violations.isEmpty(), violations::toString);
    }

    private static List<String> scan(Path root) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var counts = new HashMap<Finding, Integer>();
        try (var paths = Files.walk(root);
             var files = compiler.getStandardFileManager(diagnostics, null, null)) {
            var sources = paths.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(sources.isEmpty(), "未发现 Java 源文件");
            var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none"),
                    null, files.getJavaFileObjectsFromPaths(sources));
            for (var unit : task.parse()) {
                var path = root.toAbsolutePath().relativize(Path.of(unit.getSourceFile().toUri()));
                new References(path.toString().replace('\\', '/'), unit, counts).inspect(unit);
            }
        }
        var failures = new ArrayList<String>();
        diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                .forEach(d -> failures.add(d.toString()));
        counts.forEach((finding, count) -> {
            int limit = LEGACY.stream().filter(f -> f.finding().equals(finding)).mapToInt(Frozen::limit).sum();
            if (count > limit) {
                failures.add(finding + " 引用 " + count + " 次，上限 " + limit);
            }
        });
        return failures;
    }

    private static final class References extends TreeScanner<Void, Void> {
        private static final Pattern THIS = Pattern.compile("^(?:[A-Za-z_$][\\w$]*\\.)*this\\.");

        private record Binding(Set<String> mappers, boolean wrapped) {
        }

        private final String path;
        private final String pkg;
        private final boolean controller;
        private final Map<Finding, Integer> counts;
        private final Map<String, String> imported = new HashMap<>();
        private Map<String, Binding> fields = new HashMap<>();
        private Map<String, Binding> variables = fields;

        References(String path, CompilationUnitTree unit, Map<Finding, Integer> counts) {
            this.path = path;
            this.pkg = String.valueOf(unit.getPackageName());
            this.controller = ("." + pkg + ".").contains(".controller.");
            this.counts = counts;
        }

        private void hit(String rule, String symbol) {
            counts.merge(new Finding(path, rule, symbol), 1, Integer::sum);
        }

        void inspect(CompilationUnitTree unit) {
            if (!path.substring(0, path.lastIndexOf('/') + 1).equals(pkg.replace('.', '/') + "/")) {
                hit("package-directory", pkg);
            }
            // 新顶层模块仅以根包为公开出口，版本化 substrate 以 vN 包为出口。
            if (pkg.startsWith(ROOT)) {
                var parts = pkg.substring(ROOT.length()).split("\\.");
                int depth = parts[0].equals("substrate") ? 2 : 1;
                if (!EXISTING_LAYERS.contains(parts[0]) && (parts.length < depth
                        || depth == 2 && !parts[1].matches("v[1-9][0-9]*")
                        || parts.length > depth && !parts[depth].equals("internal"))) {
                    hit("module-outlet", pkg);
                }
            }
            for (var item : unit.getImports()) {
                var name = item.getQualifiedIdentifier().toString();
                imported.put(name.substring(name.lastIndexOf('.') + 1), name);
                check(name, true);
            }
            scan(unit.getPackageAnnotations(), null);
            scan(unit.getTypeDecls(), null);
        }

        private void check(String name, boolean declaration) {
            int internal = name.indexOf(".internal.");
            if (internal > 0 && !(pkg + ".").startsWith(name.substring(0, internal + 1))) {
                hit("foreign-internal", name);
            }
            for (String part : name.split("\\.")) {
                if (JDBC.contains(part)) {
                    hit("raw-jdbc", part);
                }
            }
            if (controller) {
                var mapper = MAPPER.matcher(name);
                if (declaration && name.contains(".mapper.")) {
                    hit("mapper-import", name);
                } else if (mapper.matches()) {
                    hit("mapper-use", name);
                }
            }
        }

        private void collectMappers(Tree type, Set<String> mappers) {
            if (type instanceof ParameterizedTypeTree parameterized) {
                collectMappers(parameterized.getType(), mappers);
                for (var argument : parameterized.getTypeArguments()) {
                    collectMappers(argument, mappers);
                }
            } else if (type instanceof ArrayTypeTree array) {
                collectMappers(array.getType(), mappers);
            } else if (type instanceof WildcardTree wildcard) {
                collectMappers(wildcard.getBound(), mappers);
            } else if (type instanceof MemberSelectTree || type instanceof IdentifierTree) {
                String name = type.toString();
                String qualified = imported.getOrDefault(name, name);
                if (qualified.endsWith("Mapper") && MAPPER.matcher(qualified).matches()) {
                    mappers.add(qualified);
                }
            }
        }

        private void declare(VariableTree variable) {
            var mappers = new HashSet<String>();
            collectMappers(variable.getType(), mappers);
            // 同名的非 Mapper 参数也会遮蔽字段，显式 this 仍应查找字段。
            boolean wrapped = variable.getType() instanceof ParameterizedTypeTree
                    || variable.getType() instanceof ArrayTypeTree;
            variables.put(variable.getName().toString(), new Binding(mappers, wrapped));
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            if (!controller) {
                return super.visitClass(node, unused);
            }
            var outerFields = fields;
            var outerVariables = variables;
            fields = new HashMap<>(outerFields);
            variables = fields;
            try {
                for (var member : node.getMembers()) {
                    if (member instanceof VariableTree field) {
                        declare(field);
                    }
                }
                return super.visitClass(node, unused);
            } finally {
                fields = outerFields;
                variables = outerVariables;
            }
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            if (!controller) {
                return super.visitMethod(node, unused);
            }
            var enclosing = variables;
            variables = new HashMap<>(enclosing);
            try {
                node.getParameters().forEach(this::declare);
                return super.visitMethod(node, unused);
            } finally {
                variables = enclosing;
            }
        }

        @Override
        public Void visitIdentifier(IdentifierTree node, Void unused) {
            var name = node.getName().toString();
            recordAccess(variables.get(name), "");
            check(imported.getOrDefault(name, name), false);
            return null;
        }

        private void recordAccess(Binding binding, String suffix) {
            if (binding != null) {
                for (String mapper : binding.mappers()) {
                    hit("mapper-field", mapper + suffix);
                }
            }
        }

        // provider.getObject().deleteById 和数组下标访问按最终成员计数，保留参数中的独立引用。
        private boolean wrappedAccess(MemberSelectTree node) {
            Tree receiver = node.getExpression();
            var arguments = new ArrayList<Tree>();
            while (receiver instanceof ArrayAccessTree array) {
                arguments.add(array.getIndex());
                receiver = array.getExpression();
            }
            if (receiver instanceof MethodInvocationTree call
                    && call.getMethodSelect() instanceof MemberSelectTree method) {
                arguments.addAll(call.getTypeArguments());
                arguments.addAll(call.getArguments());
                receiver = method.getExpression();
            }
            String name = receiver.toString();
            String field = THIS.matcher(name).replaceFirst("");
            var binding = (field.equals(name) ? variables : fields).get(field);
            if (binding == null || !binding.wrapped() || binding.mappers().isEmpty()) {
                return false;
            }
            recordAccess(binding, "." + node.getIdentifier());
            scan(arguments, null);
            return true;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            if (controller && (node.getExpression() instanceof ArrayAccessTree
                    || node.getExpression() instanceof MethodInvocationTree) && wrappedAccess(node)) {
                return null;
            }
            // 每条限定名只计一次。含调用、泛型或数组的表达式继续向下访问。
            var root = node.getExpression();
            while (root instanceof MemberSelectTree member) {
                root = member.getExpression();
            }
            if (root instanceof IdentifierTree id) {
                var first = id.getName().toString();
                var name = imported.getOrDefault(first, first) + node.toString().substring(first.length());
                var access = THIS.matcher(name).replaceFirst("");
                int dot = access.indexOf('.');
                var field = dot < 0 ? access : access.substring(0, dot);
                var scope = access.equals(name) ? variables : fields;
                recordAccess(scope.get(field), access.substring(field.length()));
                check(name, false);
                return null;
            }
            return super.visitMemberSelect(node, unused);
        }
    }

    @TempDir
    Path fixture;

    private List<String> violations(String path, String source) throws IOException {
        var file = fixture.resolve(path);
        Files.createDirectories(file.getParent());
        String pkg = path.substring(0, path.lastIndexOf('/')).replace('/', '.');
        Files.writeString(file, "package " + pkg + ";\n" + source);
        return scan(fixture);
    }

    @Test
    void rejectsNewControllerImportsAndQualifiedReferences() throws IOException {
        var file = CONTROLLER + "NewController.java";
        for (String body : List.of("import " + TEAM_MAPPER + "; class C {}",
                "import com.stonewu.fusion.mapper.team.*; class C {}",
                "class C { C(" + TEAM_MAPPER + " m) {} }",
                "class C { void run() { " + TEAM_MAPPER + " m; } }")) {
            assertTrue(violations(file, body).toString().contains("mapper-"), body);
        }
    }

    @Test
    void freezesEachImportAndUseIndependently() throws IOException {
        String prefix = "import " + TEAM_MAPPER + "; class C { TeamMemberMapper member; ";
        assertTrue(violations(TEAM, prefix + "}").isEmpty());
        assertFalse(violations(TEAM, prefix + "TeamMemberMapper another; }").isEmpty());
        assertFalse(violations(TEAM, prefix + "void run() { this.member.insert(row); } }").isEmpty());
        assertFalse(violations(TEAM, prefix + "com.stonewu.fusion.mapper.TeamMapper other; }").isEmpty());
        assertTrue(violations(TEAM, "class C {}").isEmpty());
    }

    @Test
    void freezesMapperAccessAcrossFieldDeclarations() throws IOException {
        String imported = "import " + TEAM_MAPPER + "; ";
        String controller = "class TeamController { private final ";
        String field = " teamMemberMapper; void run() { ";
        String qualified = controller + TEAM_MAPPER + field;
        String direct = imported + controller + "TeamMemberMapper" + field;
        String provider = imported + "import org.springframework.beans.factory.ObjectProvider; "
                + controller + "ObjectProvider<TeamMemberMapper>" + field;
        for (String prefix : List.of(qualified, direct, provider)) {
            assertEquals(List.of(), violations(TEAM, prefix + "} }"));
        }
        String count = "teamMemberMapper.getObject().selectCount(null); ";
        assertEquals(List.of(), violations(TEAM, provider + count + "} }"));
        assertMapperCall(provider + count + count + "} }", "selectCount");
        assertAll(
                () -> assertMapperCall(qualified + "teamMemberMapper.deleteById(1); } }", "deleteById"),
                () -> assertMapperCall(direct + "TeamController.this.teamMemberMapper.deleteById(1); } }",
                        "deleteById"),
                () -> assertMapperCall(provider + "teamMemberMapper.getObject().deleteById(1); } }", "deleteById"));
    }

    private void assertMapperCall(String source, String method) throws IOException {
        var finding = new Finding(TEAM, "mapper-field", TEAM_MAPPER + "." + method);
        var failures = violations(TEAM, source);
        assertEquals(1, failures.size(), failures::toString);
        assertTrue(failures.getFirst().contains(finding.toString()), failures::toString);
    }

    @Test
    void tracksMapperParametersOnlyWithinTheirScope() throws IOException {
        String prefix = "import " + TEAM_MAPPER + "; class C { ";
        String other = "void other(Other m) { m.insert(row); } }";
        assertAll(
                () -> assertMapperCall(prefix + "C(TeamMemberMapper m) { m.insert(row); } " + other, "insert"),
                () -> assertMapperCall(prefix + "void run(" + TEAM_MAPPER + " m) { m.insert(row); } " + other,
                        "insert"),
                () -> assertMapperCall(prefix + "void run(List<? extends TeamMemberMapper[]> m) { "
                        + "m.get(0)[0].insert(row); } " + other, "insert"),
                () -> assertMapperCall(prefix + "TeamMemberMapper m; void run(Other m) { this.m.insert(row); } }",
                        "insert"));
        assertEquals(List.of(), violations(TEAM, prefix + "TeamMemberMapper m; " + other));
    }

    @Test
    void rejectsRawSqlAndPrivateModules() throws IOException {
        String file = "com/stonewu/fusion/service/C.java";
        for (String source : List.of("class C { JdbcTemplate jdbc; }",
                "class C { NamedParameterJdbcTemplate jdbc; }",
                "class C { void run() { java.sql.DriverManager.getConnection(url); } }")) {
            assertTrue(violations(file, source).toString().contains("raw-jdbc"));
        }
        assertTrue(violations(file, "import a.b.internal.*; class C {}").toString().contains("foreign-internal"));
        assertTrue(violations(file, "class C { a.b.internal.Hidden h; }").toString().contains("foreign-internal"));
        assertTrue(violations(file, "class C {}").isEmpty());
        assertTrue(violations("com/stonewu/fusion/substrate/v1/extra/C.java", "class C {}")
                .toString().contains("module-outlet"));
    }

    @Test
    void ignoresCommentsLiteralsAndUnrelatedMappers() throws IOException {
        assertTrue(violations(TEAM, """
                // import com.stonewu.fusion.mapper.team.*;
                /* DriverManager */ class C {
                    String example = "a.b.internal.Hidden";
                    String block = \"\"\"
                        JdbcTemplate com.example.mapper.Bad
                        \"\"\";
                    ObjectMapper json;
                }
                """).isEmpty());
    }
}
