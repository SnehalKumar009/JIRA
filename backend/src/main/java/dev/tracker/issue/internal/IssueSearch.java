package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import dev.tracker.search.Jql;
import dev.tracker.search.JqlParser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SortField;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs JQL (ADR-0029). Every query is wrapped in the permission filter — projects the caller can
 * browse, never deleted issues — so no query, however written, reaches other issues. Results are
 * bounded, paginated with an opaque cursor (the last row's sort values), and time-limited.
 */
@Service
class IssueSearch {

    static final int MAX_LIMIT = 200;
    static final int TIMEOUT_SECONDS = 5;
    private static final TypeReference<Cursor> CURSOR = new TypeReference<>() {};

    private final DSLContext dsl;
    private final JqlCompiler compiler;
    private final Permissions permissions;
    private final ProjectDirectory projects;
    private final IssueViews views;
    private final Lookups lookups;
    private final JsonMapper json;

    IssueSearch(DSLContext dsl, JqlCompiler compiler, Permissions permissions, ProjectDirectory projects,
            IssueViews views, Lookups lookups, JsonMapper json) {
        this.dsl = dsl;
        this.compiler = compiler;
        this.permissions = permissions;
        this.projects = projects;
        this.views = views;
        this.lookups = lookups;
        this.json = json;
    }

    record Result(List<IssueViews.IssueSummary> issues, @Nullable Long total, @Nullable String nextCursor) {}

    /** The cursor carries the query's fingerprint, so it can't be replayed against another query. */
    private record Cursor(String query, List<String> after) {}

    /** Parses and compiles without running — to validate saved filters. */
    void validate(CurrentUser user, String jql) {
        compiler.compile(JqlParser.parse(jql), user, browsable(user));
    }

    Result search(CurrentUser user, String jql, int limit, @Nullable String cursor, boolean withTotal) {
        Jql.Query query = JqlParser.parse(jql);
        Set<UUID> browsable = browsable(user);
        JqlCompiler.Compiled compiled = compiler.compile(query, user, browsable);
        Condition where = ISSUE.DELETED_AT.isNull().and(ISSUE.PROJECT_ID.in(browsable)).and(compiled.where());
        String fingerprint = fingerprint(user, jql);

        List<Field<?>> sortValues = compiled.sortValues();
        List<Field<?>> select = new ArrayList<>(List.of(ISSUE.fields()));
        for (int i = 0; i < sortValues.size(); i++) {
            select.add(sortValues.get(i).as("sort_" + i));
        }
        SortField<?>[] orderBy = compiled.orderBy().toArray(SortField[]::new);
        try {
            var ordered = dsl.select(select).from(ISSUE).where(where).orderBy(orderBy);
            int fetch = Math.min(limit, MAX_LIMIT) + 1; // one extra row tells whether there is a next page
            List<Record> rows = cursor == null
                    ? ordered.limit(fetch).queryTimeout(TIMEOUT_SECONDS).fetch()
                    : ordered.seek(decode(cursor, fingerprint, sortValues)).limit(fetch).queryTimeout(TIMEOUT_SECONDS).fetch();

            boolean more = rows.size() > limit;
            List<Record> shown = more ? rows.subList(0, limit) : rows;
            String next = more ? encode(fingerprint, shown.getLast(), sortValues.size()) : null;
            Long total = withTotal
                    ? dsl.selectCount().from(ISSUE).where(where).queryTimeout(TIMEOUT_SECONDS).fetchSingle().value1().longValue()
                    : null;
            return new Result(summaries(shown.stream().map(r -> r.into(ISSUE)).toList()), total, next);
        } catch (DataAccessException e) {
            if (isTimeout(e)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                        "The query took longer than " + TIMEOUT_SECONDS + "s; narrow it down");
            }
            throw e;
        }
    }

    private Set<UUID> browsable(CurrentUser user) {
        return permissions.projectsWith(user, Permission.BROWSE_PROJECTS);
    }

    private List<IssueViews.IssueSummary> summaries(List<IssueRecord> issues) {
        Map<UUID, ProjectRef> byId = projects.byIds(issues.stream().map(IssueRecord::getProjectId).toList());
        Set<UUID> userIds = new HashSet<>();
        issues.forEach(i -> {
            if (i.getAssigneeId() != null) {
                userIds.add(i.getAssigneeId());
            }
        });
        Map<UUID, UserRef> users = lookups.users(userIds);
        return issues.stream().map(i -> views.summary(i, byId.get(i.getProjectId()).key(), users)).toList();
    }

    private String encode(String fingerprint, Record last, int sortFields) {
        List<String> after = new ArrayList<>();
        for (int i = 0; i < sortFields; i++) {
            after.add(String.valueOf(last.get("sort_" + i)));
        }
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.writeValueAsBytes(new Cursor(fingerprint, after)));
    }

    private Object[] decode(String cursor, String fingerprint, List<Field<?>> sortValues) {
        Cursor decoded;
        try {
            decoded = json.readValue(Base64.getUrlDecoder().decode(cursor), CURSOR);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
        if (!decoded.query().equals(fingerprint) || decoded.after().size() != sortValues.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The cursor belongs to a different query");
        }
        Object[] values = new Object[sortValues.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = sortValues.get(i).getDataType().convert(decoded.after().get(i));
        }
        return values;
    }

    private static String fingerprint(CurrentUser user, String jql) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((user.userId() + "\n" + jql.strip()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && "57014".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
