package io.reconguard.reconciliation.reporting;

import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.management.service.ReconciliationManagementService;
import io.reconguard.reconciliation.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Iterator;
import java.util.stream.Stream;

/** G5.8: streams a tenant's reconciliations as CSV or JSON without materialising the result set. */
@Service
public class ReconciliationExportService {

    public static final String CSV_HEADER =
            "id,tenantId,orderId,type,status,amount,currency,eventTimestamp,matchedWithTransactionId,createdAt";

    private final TransactionRepository transactions;

    public ReconciliationExportService(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    public static void validate(String status, String format, Instant from, Instant to) {
        if (status != null && !ReconciliationManagementService.STATUSES.contains(status)) {
            throw new IllegalArgumentException("status must be one of " + ReconciliationManagementService.STATUSES);
        }
        if (!"csv".equals(format) && !"json".equals(format)) {
            throw new IllegalArgumentException("format must be csv or json");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
    }

    @Transactional(readOnly = true)
    public long export(String tenantId, String status, Instant from, Instant to, String format, OutputStream out)
            throws IOException {
        boolean csv = "csv".equals(format);
        Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8);
        long n = 0;
        w.write(csv ? CSV_HEADER + "\n" : "[");
        try (Stream<TransactionRecord> s = transactions.streamForExport(tenantId, status, from, to)) {
            Iterator<TransactionRecord> it = s.iterator();
            while (it.hasNext()) {
                TransactionRecord t = it.next();
                w.write(csv ? csvRow(t) : (n == 0 ? "" : ",") + jsonRow(t));
                if (++n % 500 == 0) {
                    w.flush();
                }
            }
        }
        if (!csv) {
            w.write("]");
        }
        w.flush();
        return n;
    }

    static String csvRow(TransactionRecord t) {
        return String.join(",", cell(t.getId()), cell(t.getTenantId()), cell(t.getOrderId()), cell(t.getType()),
                cell(t.getStatus()), cell(t.getAmount()), cell(t.getCurrency()), cell(t.getEventTimestamp()),
                cell(t.getMatchedWithTransactionId()), cell(t.getCreatedAt())) + "\n";
    }

    /** RFC 4180 quoting, plus an apostrophe prefix against spreadsheet formula injection in text cells. */
    static String cell(Object v) {
        if (v == null) {
            return "";
        }
        String s = v.toString();
        if (!(v instanceof Number) && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    static String jsonRow(TransactionRecord t) {
        return "{" + j("id", t.getId()) + "," + j("tenantId", t.getTenantId()) + "," + j("orderId", t.getOrderId()) + ","
                + j("type", t.getType()) + "," + j("status", t.getStatus()) + ","
                + "\"amount\":" + (t.getAmount() == null ? "null" : t.getAmount().toPlainString()) + ","
                + j("currency", t.getCurrency()) + "," + j("eventTimestamp", t.getEventTimestamp()) + ","
                + j("matchedWithTransactionId", t.getMatchedWithTransactionId()) + ","
                + j("createdAt", t.getCreatedAt()) + "}";
    }

    private static String j(String k, Object v) {
        return "\"" + k + "\":" + (v == null ? "null" : "\"" + esc(v.toString()) + "\"");
    }

    private static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }
}
