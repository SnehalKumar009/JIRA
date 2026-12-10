/**
 * Search module (FEATURES §3.6): the JQL language — parsing a query into a typed syntax tree
 * ({@link dev.tracker.search.Jql}). Pure: no database. The issue module compiles the tree into SQL
 * against the field registry and the permission model (ADR-0029).
 */
@NullMarked
package dev.tracker.search;

import org.jspecify.annotations.NullMarked;
