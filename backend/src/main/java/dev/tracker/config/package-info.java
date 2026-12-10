/**
 * Config module (FEATURES §3.4, DOMAIN_MODEL §3.3): the scheme layer that makes projects
 * configurable — statuses, issue types, priorities, resolutions, versioned workflows with rule-
 * carrying transitions, the schemes that bind them to projects, and the field registry.
 * Tracker administrators change it; everyone else reads what applies to their projects.
 */
@NullMarked
package dev.tracker.config;

import org.jspecify.annotations.NullMarked;
