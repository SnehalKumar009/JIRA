package dev.tracker.board.internal;

import dev.tracker.project.ProjectCreated;
import dev.tracker.project.ProjectDirectory;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Every project gets a board (decision M6-2): new projects in their creating transaction, and
 * projects created before boards existed once at startup. A project can't delete its last board,
 * so the startup pass only ever finds those older projects.
 */
@Component
class DefaultBoards implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DefaultBoards.class);
    static final String NAME = "Board";

    private final BoardService boards;
    private final BoardStore store;
    private final ProjectDirectory projects;

    DefaultBoards(BoardService boards, BoardStore store, ProjectDirectory projects) {
        this.boards = boards;
        this.store = store;
        this.projects = projects;
    }

    @EventListener
    void on(ProjectCreated event) {
        boards.createDefault(event.projectId(), NAME);
    }

    @Override
    public void run(ApplicationArguments args) {
        List<UUID> missing = store.projectsWithoutBoards(projects.allIds());
        missing.forEach(id -> boards.createDefault(id, NAME));
        if (!missing.isEmpty()) {
            log.info("Created default boards for {} existing project(s)", missing.size());
        }
    }
}
