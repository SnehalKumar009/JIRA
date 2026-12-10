package dev.tracker.access;

/**
 * Project permissions, named as in Jira. Which roles hold each is data — the permission scheme —
 * not code. Must match the CHECK constraint on permission_grant.
 */
public enum Permission {
    BROWSE_PROJECTS("See the project and its issues"),
    ADMINISTER_PROJECTS("Change project settings, components and people"),
    CREATE_ISSUES("Create issues"),
    EDIT_ISSUES("Edit issues"),
    DELETE_ISSUES("Delete issues"),
    TRANSITION_ISSUES("Move issues through the workflow"),
    ASSIGN_ISSUES("Assign issues to people"),
    ASSIGNABLE_USER("Be assigned issues"),
    ADD_COMMENTS("Comment on issues"),
    EDIT_OWN_COMMENTS("Edit own comments"),
    EDIT_ALL_COMMENTS("Edit anyone's comments"),
    DELETE_OWN_COMMENTS("Delete own comments"),
    DELETE_ALL_COMMENTS("Delete anyone's comments");

    private final String description;

    Permission(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
