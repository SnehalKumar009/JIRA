package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.ISSUE_COMPONENT;

import dev.tracker.config.Catalogue;
import dev.tracker.config.Catalogues;
import dev.tracker.config.StatusCategory;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import dev.tracker.search.Jql;
import dev.tracker.search.JqlException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jooq.CaseValueStep;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;

/**
 * Compiles a JQL syntax tree into a jOOQ condition and sort order (ADR-0029). Values are resolved
 * to IDs here and bound as parameters — never pasted into SQL. Permission filtering is not done
 * here but added around the result by {@link IssueSearch}, so no query can skip it.
 */
@Component
class JqlCompiler {

    private static final Pattern KEY = Pattern.compile("([A-Za-z][A-Za-z0-9_]{1,9})-([1-9][0-9]{0,17})");
    private static final OffsetDateTime NEVER = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final BigDecimal NO_POINTS = new BigDecimal("1000000");

    private final DSLContext dsl;
    private final Catalogues catalogues;
    private final UserDirectory users;
    private final ProjectDirectory projects;

    JqlCompiler(DSLContext dsl, Catalogues catalogues, UserDirectory users, ProjectDirectory projects) {
        this.dsl = dsl;
        this.catalogues = catalogues;
        this.users = users;
        this.projects = projects;
    }

    /** The compiled query: the filter, and sort keys whose last one is always the issue ID. */
    record Compiled(Condition where, List<SortField<?>> orderBy, List<Field<?>> sortValues) {}

    /** Everything one compilation needs about the caller. */
    private record Scope(CurrentUser user, Set<UUID> browsableProjects) {}

    Compiled compile(Jql.Query query, CurrentUser user, Set<UUID> browsableProjects) {
        Scope scope = new Scope(user, browsableProjects);
        Condition where = query.where() == null ? DSL.trueCondition() : clause(query.where(), scope);
        List<SortField<?>> orderBy = new ArrayList<>();
        List<Field<?>> sortValues = new ArrayList<>();
        List<Jql.Sort> sorts = query.orderBy().isEmpty()
                ? List.of(new Jql.Sort(new Jql.Field("created", new Jql.Position(1, 1)), true))
                : query.orderBy();
        Set<JqlField> seen = new HashSet<>();
        for (Jql.Sort sort : sorts) {
            JqlField field = field(sort.field());
            if (!field.sortable) {
                throw new JqlException("Can't order by " + sort.field().name(), sort.field().position());
            }
            if (!seen.add(field)) {
                throw new JqlException(sort.field().name() + " appears twice in ORDER BY", sort.field().position());
            }
            for (Field<?> value : sortKey(field, scope)) {
                sortValues.add(value);
                orderBy.add(sort.descending() ? value.desc() : value.asc());
            }
        }
        // The ID makes the order total, so cursor pagination never skips or repeats an issue.
        sortValues.add(ISSUE.ID);
        orderBy.add(ISSUE.ID.asc());
        return new Compiled(where, orderBy, sortValues);
    }

    // ---- Clauses -----------------------------------------------------------------------------------

    private Condition clause(Jql.Clause clause, Scope scope) {
        return switch (clause) {
            case Jql.And and -> DSL.and(and.clauses().stream().map(c -> clause(c, scope)).toList());
            case Jql.Or or -> DSL.or(or.clauses().stream().map(c -> clause(c, scope)).toList());
            case Jql.Compare c -> {
                JqlField field = comparable(c.field());
                Condition match = matches(field, List.of(c.value()), scope);
                yield c.negated() ? doesNotMatch(field, match) : match;
            }
            case Jql.InList in -> {
                JqlField field = comparable(in.field());
                Condition match = matches(field, in.values(), scope);
                yield in.negated() ? doesNotMatch(field, match) : match;
            }
            case Jql.Empty e -> {
                JqlField field = field(e.field());
                if (!field.emptiable) {
                    throw new JqlException(e.field().name() + " is never empty", e.field().position());
                }
                Condition empty = empty(field);
                yield e.negated() ? DSL.not(empty) : empty;
            }
        };
    }

    /**
     * {@code !=} and {@code NOT IN} follow SQL — and Jira: an issue with no value matches neither
     * {@code assignee = x} nor {@code assignee != x}. Use {@code IS EMPTY} for those.
     */
    private static Condition doesNotMatch(JqlField field, Condition match) {
        return switch (field) {
            case ASSIGNEE -> DSL.not(match).and(ISSUE.ASSIGNEE_ID.isNotNull());
            case RESOLUTION -> DSL.not(match).and(ISSUE.RESOLUTION_ID.isNotNull());
            case PARENT -> DSL.not(match).and(ISSUE.PARENT_ID.isNotNull());
            default -> DSL.not(match);
        };
    }

    /** The issue's field equals one of the values (for multi-valued fields: contains one of them). */
    private Condition matches(JqlField field, List<Jql.Operand> operands, Scope scope) {
        return switch (field) {
            case PROJECT -> ISSUE.PROJECT_ID.in(values(operands, v -> project(v, scope).id()));
            case KEY -> DSL.or(operands.stream().map(o -> issueKey(value(o), scope)).toList());
            case ISSUE_TYPE -> ISSUE.ISSUE_TYPE_ID.in(values(operands, v -> named(v, catalogues.issueTypes(),
                    Catalogue.IssueType::id, Catalogue.IssueType::name, "issue type")));
            case STATUS -> ISSUE.STATUS_ID.in(values(operands, v -> named(v, catalogues.statuses(),
                    Catalogue.Status::id, Catalogue.Status::name, "status")));
            case STATUS_CATEGORY -> ISSUE.STATUS_ID.in(operands.stream()
                    .flatMap(o -> statusesInCategory(value(o)).stream()).toList());
            case PRIORITY -> ISSUE.PRIORITY_ID.in(values(operands, v -> named(v, catalogues.priorities(),
                    Catalogue.Priority::id, Catalogue.Priority::name, "priority")));
            case RESOLUTION -> ISSUE.RESOLUTION_ID.in(values(operands, v -> named(v, catalogues.resolutions(),
                    Catalogue.Resolution::id, Catalogue.Resolution::name, "resolution")));
            case ASSIGNEE -> ISSUE.ASSIGNEE_ID.in(people(operands, scope));
            case REPORTER -> ISSUE.REPORTER_ID.in(people(operands, scope));
            case LABELS -> DSL.or(operands.stream()
                    // Bound with the column's own type (text[]): Postgres has no text[] @> varchar[].
                    .map(o -> DSL.condition("{0} @> {1}", ISSUE.LABELS, DSL.val(new String[] {value(o).text()}, ISSUE.LABELS)))
                    .toList());
            case COMPONENTS -> DSL.exists(DSL.selectOne().from(ISSUE_COMPONENT)
                    .where(ISSUE_COMPONENT.ISSUE_ID.eq(ISSUE.ID))
                    .and(ISSUE_COMPONENT.COMPONENT_ID.in(operands.stream()
                            .flatMap(o -> components(value(o), scope).stream()).toList())));
            case PARENT -> ISSUE.PARENT_ID.in(operands.stream().map(o -> parentId(value(o), scope))
                    .filter(Objects::nonNull).toList());
            default -> throw new IllegalStateException(field.name());
        };
    }

    private static Condition empty(JqlField field) {
        return switch (field) {
            case RESOLUTION -> ISSUE.RESOLUTION_ID.isNull();
            case ASSIGNEE -> ISSUE.ASSIGNEE_ID.isNull();
            case LABELS -> DSL.cardinality(ISSUE.LABELS).eq(0);
            case COMPONENTS -> DSL.notExists(DSL.selectOne().from(ISSUE_COMPONENT).where(ISSUE_COMPONENT.ISSUE_ID.eq(ISSUE.ID)));
            case PARENT -> ISSUE.PARENT_ID.isNull();
            case RESOLVED -> ISSUE.RESOLVED_AT.isNull();
            case DUE_DATE -> ISSUE.DUE_DATE.isNull();
            case STORY_POINTS -> ISSUE.STORY_POINTS.isNull();
            default -> throw new IllegalStateException(field.name());
        };
    }

    // ---- Values ------------------------------------------------------------------------------------

    /** Projects the caller can't browse are reported exactly like projects that don't exist. */
    private ProjectRef project(Jql.Value value, Scope scope) {
        return projects.byKey(value.text())
                .filter(p -> scope.browsableProjects().contains(p.id()))
                .orElseThrow(() -> new JqlException("No project '" + value.text() + "' that you can see", value.position()));
    }

    private Condition issueKey(Jql.Value value, Scope scope) {
        Matcher m = KEY.matcher(value.text());
        if (!m.matches()) {
            throw new JqlException("'" + value.text() + "' isn't an issue key like WEB-12", value.position());
        }
        return projects.byKey(m.group(1))
                .filter(p -> scope.browsableProjects().contains(p.id()))
                .map(p -> ISSUE.PROJECT_ID.eq(p.id()).and(ISSUE.NUMBER.eq(Long.parseLong(m.group(2)))))
                .orElse(DSL.falseCondition());
    }

    private UUID parentId(Jql.Value value, Scope scope) {
        Matcher m = KEY.matcher(value.text());
        if (!m.matches()) {
            throw new JqlException("'" + value.text() + "' isn't an issue key like WEB-12", value.position());
        }
        return projects.byKey(m.group(1))
                .filter(p -> scope.browsableProjects().contains(p.id()))
                .flatMap(p -> dsl.select(ISSUE.ID).from(ISSUE)
                        .where(ISSUE.PROJECT_ID.eq(p.id()))
                        .and(ISSUE.NUMBER.eq(Long.parseLong(m.group(2))))
                        .and(ISSUE.DELETED_AT.isNull())
                        .fetchOptional(ISSUE.ID))
                .orElse(null);
    }

    private List<UUID> components(Jql.Value value, Scope scope) {
        List<UUID> ids = projects.componentsNamed(value.text(), scope.browsableProjects()).stream()
                .map(ProjectDirectory.ComponentRef::id).toList();
        if (ids.isEmpty()) {
            throw new JqlException("No component '" + value.text() + "' in the projects you can see", value.position());
        }
        return ids;
    }

    /** Usernames, or currentUser(). */
    private List<UUID> people(List<Jql.Operand> operands, Scope scope) {
        List<UUID> ids = new ArrayList<>();
        for (Jql.Operand operand : operands) {
            if (operand instanceof Jql.Function fn) {
                ids.add(currentUser(fn, scope));
            } else {
                Jql.Value v = (Jql.Value) operand;
                ids.add(users.findByUsername(v.text()).map(UserRef::id)
                        .orElseThrow(() -> new JqlException("No user '" + v.text() + "'", v.position())));
            }
        }
        return ids;
    }

    private static UUID currentUser(Jql.Function fn, Scope scope) {
        if (!fn.name().equalsIgnoreCase("currentUser")) {
            throw new JqlException("Unknown function " + fn.name() + "(); the only function in P0 is currentUser()",
                    fn.position());
        }
        if (!fn.arguments().isEmpty()) {
            throw new JqlException("currentUser() takes no arguments", fn.position());
        }
        return scope.user().userId();
    }

    private List<UUID> statusesInCategory(Jql.Value value) {
        StatusCategory category = switch (value.text().strip().toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "")) {
            case "todo", "new" -> StatusCategory.TODO;
            case "inprogress", "indeterminate" -> StatusCategory.IN_PROGRESS;
            case "done", "complete" -> StatusCategory.DONE;
            default -> throw new JqlException("Status categories are \"To Do\", \"In Progress\" and \"Done\"",
                    value.position());
        };
        return catalogues.statuses().stream().filter(s -> s.category() == category).map(Catalogue.Status::id).toList();
    }

    /** Catalogue entry by name (ignoring case) or ID; retired entries count, since issues may still use them. */
    private static <T> UUID named(Jql.Value value, List<T> entries, Function<T, UUID> id, Function<T, String> name,
            String what) {
        return entries.stream()
                .filter(e -> name.apply(e).equalsIgnoreCase(value.text().strip()) || id.apply(e).toString().equals(value.text()))
                .map(id)
                .findFirst()
                .orElseThrow(() -> new JqlException("No " + what + " named '" + value.text() + "'; known: "
                        + entries.stream().map(name).sorted().collect(Collectors.joining(", ")), value.position()));
    }

    private static <R> List<R> values(List<Jql.Operand> operands, Function<Jql.Value, R> resolve) {
        return operands.stream().map(o -> resolve.apply(value(o))).toList();
    }

    private static Jql.Value value(Jql.Operand operand) {
        if (operand instanceof Jql.Function fn) {
            throw new JqlException(fn.name() + "() can't be used here", fn.position());
        }
        return (Jql.Value) operand;
    }

    // ---- Fields and sorting ------------------------------------------------------------------------

    private JqlField field(Jql.Field name) {
        JqlField field = JqlField.named(name.name())
                .orElseThrow(() -> new JqlException("Unknown field '" + name.name() + "'", name.position()));
        // Tie every JQL field to the registry, so renames and future custom fields stay consistent.
        if (field != JqlField.STATUS_CATEGORY && catalogues.fields().stream().noneMatch(f -> f.key().equals(field.key))) {
            throw new JqlException("Field '" + name.name() + "' isn't in the field registry", name.position());
        }
        return field;
    }

    private JqlField comparable(Jql.Field name) {
        JqlField field = field(name);
        if (!field.comparable) {
            String why = field == JqlField.SUMMARY ? "text search (~) isn't available in P0"
                    : "only IS EMPTY and ORDER BY work on it in P0 (date and number comparisons aren't available)";
            throw new JqlException("Can't compare " + name.name() + " with =, != or IN: " + why, name.position());
        }
        return field;
    }

    /**
     * Non-null sort expressions: empty values sort after any real value ascending (before, descending).
     * Catalogue orders come in as CASE expressions — this module may not join config's tables.
     */
    private List<Field<?>> sortKey(JqlField field, Scope scope) {
        return switch (field) {
            case CREATED -> List.of(ISSUE.CREATED_AT);
            case UPDATED -> List.of(ISSUE.UPDATED_AT);
            case RESOLVED -> List.of(DSL.coalesce(ISSUE.RESOLVED_AT, DSL.inline(NEVER)));
            case DUE_DATE -> List.of(DSL.coalesce(ISSUE.DUE_DATE, DSL.inline(LocalDate.of(9999, 12, 31))));
            case STORY_POINTS -> List.of(DSL.coalesce(ISSUE.STORY_POINTS, DSL.inline(NO_POINTS)));
            case SUMMARY -> List.of(DSL.lower(ISSUE.SUMMARY));
            case KEY, PROJECT -> {
                Map<UUID, ProjectRef> visible = projects.byIds(scope.browsableProjects());
                List<UUID> byKey = visible.values().stream().sorted(Comparator.comparing(ProjectRef::key))
                        .map(ProjectRef::id).toList();
                yield field == JqlField.KEY ? List.of(rank(ISSUE.PROJECT_ID, byKey), ISSUE.NUMBER) : List.of(rank(ISSUE.PROJECT_ID, byKey));
            }
            // As in Jira, a higher priority is "greater": ORDER BY priority DESC puts Highest first.
            case PRIORITY -> List.of(rank(ISSUE.PRIORITY_ID, catalogues.priorities().stream()
                    .sorted(Comparator.comparingInt(Catalogue.Priority::position).reversed())
                    .map(Catalogue.Priority::id).toList()));
            case RESOLUTION -> List.of(rank(ISSUE.RESOLUTION_ID, catalogues.resolutions().stream()
                    .sorted(Comparator.comparingInt(Catalogue.Resolution::position)).map(Catalogue.Resolution::id).toList()));
            case STATUS -> List.of(rank(ISSUE.STATUS_ID, catalogues.statuses().stream()
                    .sorted(Comparator.comparing((Catalogue.Status s) -> s.category().ordinal())
                            .thenComparing(s -> s.name().toLowerCase(Locale.ROOT)))
                    .map(Catalogue.Status::id).toList()));
            case ISSUE_TYPE -> List.of(rank(ISSUE.ISSUE_TYPE_ID, catalogues.issueTypes().stream()
                    .sorted(Comparator.comparing((Catalogue.IssueType t) -> -t.level())
                            .thenComparing(t -> t.name().toLowerCase(Locale.ROOT)))
                    .map(Catalogue.IssueType::id).toList()));
            case ASSIGNEE -> List.of(rank(ISSUE.ASSIGNEE_ID, peopleByName(ISSUE.ASSIGNEE_ID, scope)));
            case REPORTER -> List.of(rank(ISSUE.REPORTER_ID, peopleByName(ISSUE.REPORTER_ID, scope)));
            default -> throw new IllegalStateException(field.name());
        };
    }

    /** The people appearing in that column of visible issues, by display name. */
    private List<UUID> peopleByName(Field<UUID> column, Scope scope) {
        Collection<UUID> ids = dsl.selectDistinct(column).from(ISSUE)
                .where(ISSUE.PROJECT_ID.in(scope.browsableProjects()))
                .and(column.isNotNull())
                .fetch(column);
        return users.usersById(ids).values().stream()
                .sorted(Comparator.comparing((UserRef u) -> u.displayName().toLowerCase(Locale.ROOT)).thenComparing(UserRef::id))
                .map(UserRef::id).toList();
    }

    /** Position of the column's value in {@code ordered}; unknown or empty values sort last. */
    private static Field<Integer> rank(Field<UUID> column, List<UUID> ordered) {
        if (ordered.isEmpty()) {
            return DSL.inline(Integer.MAX_VALUE);
        }
        CaseValueStep<UUID> step = DSL.choose(column);
        var cases = step.when(DSL.inline(ordered.getFirst()), DSL.inline(0));
        for (int i = 1; i < ordered.size(); i++) {
            cases = cases.when(DSL.inline(ordered.get(i)), DSL.inline(i));
        }
        return cases.otherwise(DSL.inline(Integer.MAX_VALUE));
    }
}
