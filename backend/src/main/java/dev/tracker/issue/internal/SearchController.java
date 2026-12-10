package dev.tracker.issue.internal;

import dev.tracker.identity.CurrentUser;
import dev.tracker.platform.RequestId;
import dev.tracker.search.JqlException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

/** JQL search and saved filters. */
@RestController
@Tag(name = "Search")
@Validated
class SearchController {

    private final IssueSearch search;
    private final SavedFilterService filters;

    SearchController(IssueSearch search, SavedFilterService filters) {
        this.search = search;
        this.filters = filters;
    }

    record FilterRequest(@NotBlank @Size(max = 100) String name, @Size(max = 4000) String jql,
            @Nullable @Size(max = 500) String description) {}

    @GetMapping("/api/v1/search")
    @Operation(summary = "Search issues with JQL. Empty jql means every issue you can see, newest first.")
    IssueSearch.Result search(CurrentUser user,
            @RequestParam(defaultValue = "") @Size(max = 4000) String jql,
            @RequestParam(defaultValue = "50") @Min(1) @Max(IssueSearch.MAX_LIMIT) int limit,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "true") boolean total) {
        return search.search(user, jql, limit, cursor, total);
    }

    @GetMapping("/api/v1/filters")
    @Operation(summary = "Your saved filters")
    List<SavedFilterService.FilterView> filters(CurrentUser user) {
        return filters.mine(user);
    }

    @GetMapping("/api/v1/filters/{id}")
    @Operation(summary = "One of your saved filters")
    SavedFilterService.FilterView filter(CurrentUser user, @PathVariable UUID id) {
        return filters.get(user, id);
    }

    @PostMapping("/api/v1/filters")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Save a filter (private to you); the JQL is validated")
    SavedFilterService.FilterView create(CurrentUser user, @Valid @RequestBody FilterRequest r) {
        return filters.create(user, r.name(), r.jql() == null ? "" : r.jql(), r.description());
    }

    @PutMapping("/api/v1/filters/{id}")
    @Operation(summary = "Update one of your filters")
    SavedFilterService.FilterView update(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody FilterRequest r) {
        return filters.update(user, id, r.name(), r.jql() == null ? "" : r.jql(), r.description());
    }

    @DeleteMapping("/api/v1/filters/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete one of your filters")
    void delete(CurrentUser user, @PathVariable UUID id) {
        filters.delete(user, id);
    }

    /** JQL errors become 400 problems that say where: {@code line} and {@code column} for highlighting. */
    @RestControllerAdvice(assignableTypes = SearchController.class)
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
