package dev.tracker.issue.internal;

import dev.tracker.config.Catalogue;
import dev.tracker.config.Catalogues;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Names for IDs, for responses and history display text. */
@Component
class Lookups {

    private final Catalogues catalogues;
    private final UserDirectory users;

    Lookups(Catalogues catalogues, UserDirectory users) {
        this.catalogues = catalogues;
        this.users = users;
    }

    Map<UUID, Catalogue.Status> statuses() {
        return catalogues.statuses().stream().collect(Collectors.toMap(Catalogue.Status::id, Function.identity()));
    }

    Map<UUID, Catalogue.IssueType> issueTypes() {
        return catalogues.issueTypes().stream().collect(Collectors.toMap(Catalogue.IssueType::id, Function.identity()));
    }

    Map<UUID, Catalogue.Priority> priorities() {
        return catalogues.priorities().stream().collect(Collectors.toMap(Catalogue.Priority::id, Function.identity()));
    }

    Map<UUID, Catalogue.Resolution> resolutions() {
        return catalogues.resolutions().stream().collect(Collectors.toMap(Catalogue.Resolution::id, Function.identity()));
    }

    Map<String, String> fieldNames() {
        return catalogues.fields().stream().collect(Collectors.toMap(Catalogue.Field::key, Catalogue.Field::name));
    }

    Catalogue.Priority defaultPriority() {
        return catalogues.priorities().stream().filter(Catalogue.Priority::isDefault).findFirst()
                .orElseThrow(() -> new IllegalStateException("No default priority"));
    }

    Map<UUID, UserRef> users(Collection<UUID> ids) {
        return users.usersById(ids);
    }

    @Nullable String userName(@Nullable UUID id) {
        if (id == null) {
            return null;
        }
        return users.findUser(id).map(UserRef::displayName).orElse(id.toString());
    }
}
