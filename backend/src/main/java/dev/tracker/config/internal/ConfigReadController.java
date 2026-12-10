package dev.tracker.config.internal;

import dev.tracker.config.Catalogue;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Catalogues every signed-in user may read — pickers need them. */
@RestController
@RequestMapping("/api/v1/config")
@Tag(name = "Configuration")
class ConfigReadController {

    private final CatalogueService catalogues;

    ConfigReadController(CatalogueService catalogues) {
        this.catalogues = catalogues;
    }

    @GetMapping("/statuses")
    @Operation(summary = "Statuses, by category")
    List<Catalogue.Status> statuses(@RequestParam(defaultValue = "false") boolean includeRetired) {
        return catalogues.statuses(includeRetired);
    }

    @GetMapping("/issue-types")
    @Operation(summary = "Issue types, epics first")
    List<Catalogue.IssueType> issueTypes(@RequestParam(defaultValue = "false") boolean includeRetired) {
        return catalogues.issueTypes(includeRetired);
    }

    @GetMapping("/priorities")
    @Operation(summary = "Priorities, highest first")
    List<Catalogue.Priority> priorities(@RequestParam(defaultValue = "false") boolean includeRetired) {
        return catalogues.priorities(includeRetired);
    }

    @GetMapping("/resolutions")
    @Operation(summary = "Resolutions")
    List<Catalogue.Resolution> resolutions(@RequestParam(defaultValue = "false") boolean includeRetired) {
        return catalogues.resolutions(includeRetired);
    }

    @GetMapping("/fields")
    @Operation(summary = "The field registry: system fields (custom fields arrive in P1)")
    List<Catalogue.Field> fields() {
        return catalogues.fields();
    }
}
