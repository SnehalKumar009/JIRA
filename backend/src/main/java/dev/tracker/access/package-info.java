/**
 * Access module (FEATURES §3.1, DOMAIN_MODEL D11): who may do what in which project. Permissions
 * are granted to project roles by a permission scheme; roles are filled per project with users and
 * groups. Other modules ask {@link dev.tracker.access.Permissions}; they never read the tables.
 */
@NullMarked
package dev.tracker.access;

import org.jspecify.annotations.NullMarked;
