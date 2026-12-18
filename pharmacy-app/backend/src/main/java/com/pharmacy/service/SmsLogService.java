package com.pharmacy.service;

import com.pharmacy.model.SmsLog;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SmsLogService {
    private static final Logger log = Logger.getLogger(SmsLogService.class.getName());
    private final MongoTemplate mongo;

    public record DayCount(LocalDate date, long sent, long failed) {}

    /** Never throws: counting an SMS must not affect billing. */
    public void record(String branchId, String type, String reference, String status) {
        try {
            LocalDateTime now = LocalDateTime.now(InventoryService.IST);
            mongo.insert(SmsLog.builder().branchId(branchId).type(type).reference(reference).status(status)
                    .date(now.toLocalDate()).at(now).build());
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "Could not record SMS log for " + reference, e);
        }
    }

    /** Daily SMS counts for the current branch, oldest first, including days with zero. */
    public List<DayCount> lastDays(int days) {
        int n = Math.max(1, Math.min(days, 31));
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate from = today.minusDays(n - 1L);
        List<SmsLog> rows = mongo.find(Query.query(Criteria.where("branchId").is(BranchContext.requireBranchId())
                .and("date").gte(from).lte(today)), SmsLog.class);
        Map<LocalDate, long[]> byDay = new TreeMap<>();
        for (int i = 0; i < n; i++) byDay.put(from.plusDays(i), new long[2]);
        for (SmsLog r : rows) {
            long[] c = byDay.get(r.getDate());
            if (c == null) continue;
            if ("SUBMITTED".equals(r.getStatus())) c[0]++; else c[1]++;
        }
        List<DayCount> out = new ArrayList<>();
        byDay.forEach((d, c) -> out.add(new DayCount(d, c[0], c[1])));
        return out;
    }
}
