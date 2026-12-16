package com.procureflow.dto;

import java.time.Instant;

import com.procureflow.entity.ApprovalHistory;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.WorkflowAction;

public record HistoryEntryResponse(Long id, WorkflowAction action, RequestStatus previousStatus,
        RequestStatus resultingStatus, String comments, UserSummary actedBy, Instant actedAt) {

    public static HistoryEntryResponse from(ApprovalHistory entry) {
        return new HistoryEntryResponse(entry.getId(), entry.getAction(), entry.getPreviousStatus(),
                entry.getResultingStatus(), entry.getComments(), UserSummary.from(entry.getActingUser()),
                entry.getActedAt());
    }
}
