package dev.tracker.config.internal;

import dev.tracker.config.Catalogue;
import dev.tracker.config.Catalogues;
import java.util.List;
import org.springframework.stereotype.Component;

/** Includes retired entries: other modules must display what existing data refers to. */
@Component
class JooqCatalogues implements Catalogues {

    private final CatalogueService catalogues;

    JooqCatalogues(CatalogueService catalogues) {
        this.catalogues = catalogues;
    }

    @Override
    public List<Catalogue.Status> statuses() {
        return catalogues.statuses(true);
    }

    @Override
    public List<Catalogue.IssueType> issueTypes() {
        return catalogues.issueTypes(true);
    }

    @Override
    public List<Catalogue.Priority> priorities() {
        return catalogues.priorities(true);
    }

    @Override
    public List<Catalogue.Resolution> resolutions() {
        return catalogues.resolutions(true);
    }

    @Override
    public List<Catalogue.Field> fields() {
        return catalogues.fields();
    }
}
