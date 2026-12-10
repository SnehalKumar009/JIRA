package dev.tracker.project;

import java.util.UUID;

/**
 * Asked before a component is deleted. Implemented by the module that uses components (issues), so
 * this module needn't know about it — the dependency stays one-way.
 */
public interface ComponentUsage {

    boolean inUse(UUID componentId);
}
