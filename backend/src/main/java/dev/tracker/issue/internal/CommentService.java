package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.COMMENT;

import dev.tracker.access.Permission;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.CommentRecord;
import dev.tracker.platform.Outbox;
import dev.tracker.platform.RichText;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Comments in rich text. Authors edit and delete their own (Edit/Delete own comments); the
 * project's Administrators anyone's (…all comments). Deleted comments are kept, hidden (D10).
 */
@Service
class CommentService {

    private final DSLContext dsl;
    private final IssueAccess access;
    private final History history;
    private final Lookups lookups;
    private final Outbox outbox;
    private final JsonMapper json;

    CommentService(DSLContext dsl, IssueAccess access, History history, Lookups lookups, Outbox outbox, JsonMapper json) {
        this.dsl = dsl;
        this.access = access;
        this.history = history;
        this.lookups = lookups;
        this.outbox = outbox;
        this.json = json;
    }

    record CommentView(UUID id, @Nullable UserRef author, JsonNode body, OffsetDateTime createdAt,
            @Nullable OffsetDateTime editedAt, int version, boolean canEdit, boolean canDelete) {}

    List<CommentView> list(CurrentUser user, String key) {
        IssueAccess.Loaded loaded = access.load(user, key, false);
        List<CommentRecord> rows = dsl.selectFrom(COMMENT)
                .where(COMMENT.ISSUE_ID.eq(loaded.issue().getId()))
                .and(COMMENT.DELETED_AT.isNull())
                .orderBy(COMMENT.CREATED_AT, COMMENT.ID)
                .fetch();
        Map<UUID, UserRef> authors = lookups.users(rows.stream().map(CommentRecord::getAuthorId).toList());
        return rows.stream().map(c -> view(c, authors.get(c.getAuthorId()), user, loaded)).toList();
    }

    @Transactional
    CommentView add(CurrentUser user, String key, JsonNode body) {
        IssueAccess.Loaded loaded = access.load(user, key, false).requireActiveProject()
                .require(Permission.ADD_COMMENTS, "comment");
        String text = requireText(body);
        CommentRecord comment = dsl.insertInto(COMMENT)
                .set(COMMENT.ISSUE_ID, loaded.issue().getId())
                .set(COMMENT.AUTHOR_ID, user.userId())
                .set(COMMENT.BODY, JSONB.valueOf(body.toString()))
                .set(COMMENT.BODY_TEXT, text)
                .returning()
                .fetchSingle();
        history.start(loaded.issue().getId(), user.userId(), "comment").item("comment", null, null, comment.getId(), text);
        outbox.publish("comment.created", "issue", loaded.issue().getId(), Map.of("key", loaded.key(),
                "commentId", comment.getId(), "actorId", user.userId()));
        return view(comment, lookups.users(List.of(user.userId())).get(user.userId()), user, loaded);
    }

    @Transactional
    CommentView edit(CurrentUser user, String key, UUID commentId, int version, JsonNode body) {
        IssueAccess.Loaded loaded = access.load(user, key, false).requireActiveProject();
        CommentRecord comment = comment(loaded, commentId);
        if (!canEdit(comment, user, loaded)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't edit this comment");
        }
        if (comment.getVersion() != version) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The comment was changed since you loaded it; reload");
        }
        String text = requireText(body);
        CommentRecord updated = dsl.update(COMMENT)
                .set(COMMENT.BODY, JSONB.valueOf(body.toString()))
                .set(COMMENT.BODY_TEXT, text)
                .set(COMMENT.EDITED_AT, DSL.currentOffsetDateTime())
                .set(COMMENT.VERSION, COMMENT.VERSION.plus(1))
                .where(COMMENT.ID.eq(commentId))
                .returning()
                .fetchSingle();
        history.start(loaded.issue().getId(), user.userId(), "comment")
                .item("comment", comment.getId(), comment.getBodyText(), comment.getId(), text);
        outbox.publish("comment.updated", "issue", loaded.issue().getId(), Map.of("key", loaded.key(),
                "commentId", commentId, "actorId", user.userId()));
        return view(updated, lookups.users(List.of(updated.getAuthorId())).get(updated.getAuthorId()), user, loaded);
    }

    @Transactional
    void delete(CurrentUser user, String key, UUID commentId) {
        IssueAccess.Loaded loaded = access.load(user, key, false).requireActiveProject();
        CommentRecord comment = comment(loaded, commentId);
        if (!canDelete(comment, user, loaded)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't delete this comment");
        }
        dsl.update(COMMENT)
                .set(COMMENT.DELETED_AT, DSL.currentOffsetDateTime())
                .set(COMMENT.VERSION, COMMENT.VERSION.plus(1))
                .where(COMMENT.ID.eq(commentId))
                .execute();
        history.start(loaded.issue().getId(), user.userId(), "comment")
                .item("comment", comment.getId(), comment.getBodyText(), null, null);
        outbox.publish("comment.deleted", "issue", loaded.issue().getId(), Map.of("key", loaded.key(),
                "commentId", commentId, "actorId", user.userId()));
    }

    private CommentRecord comment(IssueAccess.Loaded loaded, UUID commentId) {
        return dsl.fetchOptional(COMMENT, COMMENT.ID.eq(commentId)
                        .and(COMMENT.ISSUE_ID.eq(loaded.issue().getId())).and(COMMENT.DELETED_AT.isNull()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such comment"));
    }

    private static String requireText(JsonNode body) {
        String text = RichText.validate(body);
        if (text.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A comment can't be empty");
        }
        return text;
    }

    private static boolean canEdit(CommentRecord c, CurrentUser user, IssueAccess.Loaded loaded) {
        boolean own = c.getAuthorId().equals(user.userId());
        return own ? loaded.can(Permission.EDIT_OWN_COMMENTS) : loaded.can(Permission.EDIT_ALL_COMMENTS);
    }

    private static boolean canDelete(CommentRecord c, CurrentUser user, IssueAccess.Loaded loaded) {
        boolean own = c.getAuthorId().equals(user.userId());
        return own ? loaded.can(Permission.DELETE_OWN_COMMENTS) : loaded.can(Permission.DELETE_ALL_COMMENTS);
    }

    private CommentView view(CommentRecord c, @Nullable UserRef author, CurrentUser user, IssueAccess.Loaded loaded) {
        boolean active = !loaded.project().archived();
        return new CommentView(c.getId(), author, json.readTree(c.getBody().data()), c.getCreatedAt(), c.getEditedAt(),
                c.getVersion(), active && canEdit(c, user, loaded), active && canDelete(c, user, loaded));
    }
}
