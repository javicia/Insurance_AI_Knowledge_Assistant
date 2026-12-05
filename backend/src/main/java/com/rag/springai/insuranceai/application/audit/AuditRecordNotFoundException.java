package com.rag.springai.insuranceai.application.audit;

import com.rag.springai.insuranceai.application.shared.exception.ResourceNotFoundException;

public final class AuditRecordNotFoundException extends ResourceNotFoundException {

    public AuditRecordNotFoundException(String traceId) {
        super("AUDIT_RECORD_NOT_FOUND", "No audit record found for trace id " + traceId);
    }
}
