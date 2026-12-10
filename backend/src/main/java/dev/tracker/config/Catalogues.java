package dev.tracker.config;

import java.util.List;

/** Read access to the global catalogues and the field registry for other modules. */
public interface Catalogues {

    List<Catalogue.Status> statuses();

    List<Catalogue.IssueType> issueTypes();

    List<Catalogue.Priority> priorities();

    List<Catalogue.Resolution> resolutions();

    List<Catalogue.Field> fields();
}
