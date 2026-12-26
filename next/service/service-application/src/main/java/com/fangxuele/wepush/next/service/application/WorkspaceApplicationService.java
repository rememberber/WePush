package com.fangxuele.wepush.next.service.application;

import com.fangxuele.wepush.next.service.domain.Workspace;
import com.fangxuele.wepush.next.service.domain.WorkspaceId;
import com.fangxuele.wepush.next.service.domain.WorkspaceRepository;
import com.fangxuele.wepush.next.service.domain.WorkspacePolicyRepository;

import java.time.Clock;
import java.util.List;
import java.util.ConcurrentModificationException;

public final class WorkspaceApplicationService {
    private final WorkspaceRepository workspaces;
    private final WorkspacePolicyRepository policies;
    private final ResourceIdGenerator ids;
    private final TransactionRunner transactions;
    private final Clock clock;

    public WorkspaceApplicationService(WorkspaceRepository workspaces, WorkspacePolicyRepository policies,
                                       ResourceIdGenerator ids,
                                       TransactionRunner transactions, Clock clock) {
        this.workspaces = workspaces;
        this.policies = policies;
        this.ids = ids;
        this.transactions = transactions;
        this.clock = clock;
    }

    public List<Workspace> list() {
        return workspaces.list();
    }

    public Workspace get(WorkspaceId id) {
        return workspaces.findById(id).orElseThrow(() -> new ApplicationProblem(
                ApplicationProblem.Kind.NOT_FOUND, "WORKSPACE_NOT_FOUND",
                "Workspace was not found: " + id.value()));
    }

    public Workspace rename(WorkspaceId id, String name, Long expectedVersion) {
        String normalized = ApplicationSupport.text(name, "name");
        if (normalized.length() > 120 || expectedVersion == null || expectedVersion < 0) {
            throw new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST, "WORKSPACE_UPDATE_INVALID",
                    "Workspace name must have at most 120 characters and version must be non-negative");
        }
        try {
            return transactions.required(() -> {
                Workspace current = get(id);
                if (current.version() != expectedVersion) {
                    throw new ConcurrentModificationException("Workspace changed: " + id.value());
                }
                Workspace updated = new Workspace(id, normalized, current.status(), current.createdAt(),
                        current.version() + 1);
                workspaces.save(updated, expectedVersion);
                return updated;
            });
        } catch (ConcurrentModificationException failure) {
            throw new ApplicationProblem(ApplicationProblem.Kind.CONFLICT, "RESOURCE_VERSION_CONFLICT",
                    "Workspace was changed concurrently: " + id.value());
        }
    }

    public Workspace create(String name) {
        Workspace created = new Workspace(new WorkspaceId(ids.next("ws")),
                ApplicationSupport.text(name, "name"), Workspace.Status.ACTIVE, clock.instant(), 0);
        transactions.required(() -> {
            workspaces.create(created);
            policies.createDefault(created.id(), created.createdAt());
        });
        return created;
    }
}
