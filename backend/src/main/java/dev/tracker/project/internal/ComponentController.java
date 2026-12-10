package dev.tracker.project.internal;

import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects/{key}/components")
@Tag(name = "Projects")
class ComponentController {

    private final ComponentService components;

    ComponentController(ComponentService components) {
        this.components = components;
    }

    record ComponentRequest(
            @NotBlank @Size(max = 100) String name,
            @Nullable @Size(max = 2000) String description,
            @Nullable UUID leadUserId) {}

    @GetMapping
    @Operation(summary = "List the project's components")
    List<ComponentService.ComponentView> list(CurrentUser user, @PathVariable String key) {
        return components.list(user, key);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a component (project Administrators)")
    ComponentService.ComponentView create(CurrentUser user, @PathVariable String key,
            @Valid @RequestBody ComponentRequest request) {
        return components.create(user, key, request.name(), request.description(), request.leadUserId());
    }

    @PutMapping("/{componentId}")
    @Operation(summary = "Update a component (project Administrators)")
    ComponentService.ComponentView update(CurrentUser user, @PathVariable String key, @PathVariable UUID componentId,
            @Valid @RequestBody ComponentRequest request) {
        return components.update(user, key, componentId, request.name(), request.description(), request.leadUserId());
    }

    @DeleteMapping("/{componentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a component (project Administrators)")
    void delete(CurrentUser user, @PathVariable String key, @PathVariable UUID componentId) {
        components.delete(user, key, componentId);
    }
}
