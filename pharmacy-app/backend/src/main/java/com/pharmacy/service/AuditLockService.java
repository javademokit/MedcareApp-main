package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.AuditRun;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/** Blocks back-dated changes inside a period that an approved audit has locked. */
@Service
@RequiredArgsConstructor
public class AuditLockService {
    private final MongoTemplate mongo;

    public void assertUnlocked(LocalDate date) {
        if (date == null) return;
        assertUnlocked(BranchContext.requireBranchId(), date);
    }

    public void assertUnlocked(String branchId, LocalDate date) {
        if (date == null || branchId == null) return;
        AuditRun run = mongo.findOne(query(where("branchId").is(branchId).and("status").is("LOCKED")
                .and("fromDate").lte(date).and("toDate").gte(date)), AuditRun.class);
        if (run != null) {
            throw ApiException.conflict("The period " + run.getFromDate() + " to " + run.getToDate()
                    + " is locked by audit " + run.getRunNo() + ". An admin must unlock it before changes dated "
                    + date + " are allowed.");
        }
    }
}
