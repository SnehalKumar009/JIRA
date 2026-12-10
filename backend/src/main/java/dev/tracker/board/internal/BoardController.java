package dev.tracker.board.internal;

import dev.tracker.identity.CurrentUser;
import dev.tracker.platform.RequestId;
import dev.tracker.search.JqlException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Boards. Moving a card is not a board operation: the UI calls the issue's transition and rank
 * endpoints, so every rule of the workflow and the permission scheme applies unchanged.
 */
@RestController
@Tag(name = "Boards")
@Validated
class BoardController {

    private final BoardService boards;

    BoardController(BoardService boards) {
        this.boards = boards;
    }

    record CreateRequest(@NotBlank @Size(max = 80) String name) {}

    record ColumnRequest(@Nullable UUID id, @NotBlank @Size(max = 40) String name, @NotNull List<UUID> statusIds,
            @Nullable Integer wipMin, @Nullable Integer wipMax) {}

    record QuickFilterRequest(@Nullable UUID id, @NotBlank @Size(max = 40) String name, @NotBlank @Size(max = 2000) String jql) {}

    record UpdateRequest(@NotBlank @Size(max = 80) String name, @Nullable @Size(max = 2000) String jql,
            @NotBlank String swimlanes, @NotNull List<@Valid ColumnRequest> columns,
            @Nullable List<@Valid QuickFilterRequest> quickFilters, @NotNull Integer version) {}

    @GetMapping("/api/v1/projects/{projectKey}/boards")
    @Operation(summary = "The project's boards")
    List<BoardService.BoardSummary> list(CurrentUser user, @PathVariable String projectKey) {
        return boards.list(user, projectKey);
    }

    @PostMapping("/api/v1/projects/{projectKey}/boards")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a board with a column per workflow status (project Administrators)")
    BoardService.BoardView create(CurrentUser user, @PathVariable String projectKey, @Valid @RequestBody CreateRequest r) {
        return boards.create(user, projectKey, r.name());
    }

    @GetMapping("/api/v1/boards/{boardId}")
    @Operation(summary = "A board's configuration")
    BoardService.BoardView get(CurrentUser user, @PathVariable UUID boardId) {
        return boards.get(user, boardId);
    }

    @PutMapping("/api/v1/boards/{boardId}")
    @Operation(summary = "Replace a board's configuration (project Administrators)")
    BoardService.BoardView update(CurrentUser user, @PathVariable UUID boardId, @Valid @RequestBody UpdateRequest r) {
        return boards.update(user, boardId, r.version(), r.name(), r.jql() == null ? "" : r.jql(), r.swimlanes(),
                r.columns().stream().map(c -> new BoardStore.Column(c.id(), c.name(), c.statusIds(), c.wipMin(), c.wipMax()))
                        .toList(),
                r.quickFilters() == null ? List.of() : r.quickFilters().stream()
                        .map(q -> new BoardStore.QuickFilter(q.id(), q.name(), q.jql())).toList());
    }

    @DeleteMapping("/api/v1/boards/{boardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a board; a project keeps at least one")
    void delete(CurrentUser user, @PathVariable UUID boardId) {
        boards.delete(user, boardId);
    }

    @GetMapping("/api/v1/boards/{boardId}/cards")
    @Operation(summary = "The board's cards per column, in rank order, with exact totals")
    List<BoardService.ColumnCards> cards(CurrentUser user, @PathVariable UUID boardId,
            @RequestParam(name = "quickFilter", required = false) @Nullable List<UUID> quickFilters,
            @RequestParam(defaultValue = "100") @Min(1) @Max(BoardService.MAX_CARDS_PER_COLUMN) int perColumn) {
        return boards.cards(user, boardId, quickFilters == null ? List.of() : quickFilters, perColumn);
    }

    @RestControllerAdvice(assignableTypes = BoardController.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class JqlErrors {

        @ExceptionHandler(JqlException.class)
        ProblemDetail invalidQuery(JqlException e) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
            problem.setTitle("Invalid JQL");
            problem.setProperty("line", e.position().line());
            problem.setProperty("column", e.position().column());
            String requestId = RequestId.current();
            if (requestId != null) {
                problem.setProperty("requestId", requestId);
            }
            return problem;
        }
    }
}
