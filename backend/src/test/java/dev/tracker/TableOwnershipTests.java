package dev.tracker;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Each table belongs to one module, and only that module may touch it through jOOQ — modules talk
 * through each other's Java APIs, never each other's tables (ADR-0001).
 */
class TableOwnershipTests {

    private static final Map<String, String> OWNER_BY_TABLE = Map.ofEntries(
            Map.entry("AppUser", "identity"),
            Map.entry("AppGroup", "identity"),
            Map.entry("GroupMembership", "identity"),
            Map.entry("PersonalAccessToken", "identity"),
            Map.entry("OidcSession", "identity"),
            Map.entry("AuditEvent", "audit"),
            Map.entry("SystemMetadata", "platform"),
            Map.entry("Project", "project"),
            Map.entry("ProjectKey", "project"),
            Map.entry("Component", "project"),
            Map.entry("ProjectRole", "access"),
            Map.entry("RoleActor", "access"),
            Map.entry("PermissionScheme", "access"),
            Map.entry("PermissionGrant", "access"),
            Map.entry("ProjectPermissionScheme", "access"),
            Map.entry("Status", "config"),
            Map.entry("IssueType", "config"),
            Map.entry("Priority", "config"),
            Map.entry("Resolution", "config"),
            Map.entry("Workflow", "config"),
            Map.entry("WorkflowVersion", "config"),
            Map.entry("WorkflowVersionStatus", "config"),
            Map.entry("WorkflowTransition", "config"),
            Map.entry("WorkflowTransitionFrom", "config"),
            Map.entry("IssueTypeScheme", "config"),
            Map.entry("IssueTypeSchemeEntry", "config"),
            Map.entry("WorkflowScheme", "config"),
            Map.entry("WorkflowSchemeEntry", "config"),
            Map.entry("ProjectConfig", "config"),
            Map.entry("FieldDefinition", "config"),
            Map.entry("FieldContext", "config"),
            Map.entry("FieldOption", "config"),
            Map.entry("IssueCounter", "issue"),
            Map.entry("Issue", "issue"),
            Map.entry("IssueComponent", "issue"),
            Map.entry("Comment", "issue"),
            Map.entry("ChangeGroup", "issue"),
            Map.entry("ChangeItem", "issue"),
            Map.entry("SavedFilter", "issue"),
            Map.entry("Board", "board"),
            Map.entry("BoardColumn", "board"),
            Map.entry("BoardColumnStatus", "board"),
            Map.entry("QuickFilter", "board"),
            Map.entry("OutboxEvent", "platform"));

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.tracker");

    @Test
    void onlyTheOwningModuleUsesATable() {
        OWNER_BY_TABLE.forEach((table, owner) -> noClasses()
                .that().resideOutsideOfPackages("dev.tracker." + owner + "..", "dev.tracker.jooq..")
                .should().dependOnClassesThat().haveNameMatching(
                        "dev\\.tracker\\.jooq\\.tables\\.(records\\.)?" + table + "(Record)?")
                .because(table + " belongs to the " + owner + " module")
                .check(classes));
    }
}
