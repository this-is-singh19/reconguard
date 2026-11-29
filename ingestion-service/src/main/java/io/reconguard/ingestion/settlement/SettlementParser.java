package io.reconguard.ingestion.settlement;

import io.reconguard.common.model.Money;
import io.reconguard.common.model.TransactionEventType;
import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * G2.4: parses settlement files into {@link SettlementLine}s. Parsing is all-or-nothing: any bad row rejects the file
 * with a message naming the row, so nothing is published from a half-valid file.
 * <ul>
 *   <li>CSV: header {@code reference,orderId,amount,currency,date[,type][,gateway]}; amount in major units, date
 *       ISO date or instant, type SETTLEMENT (default) or FEE.</li>
 *   <li>CAMT.053 (ISO 20022 bank statement): each {@code Ntry}; CRDT is SETTLEMENT, DBIT is FEE. Reference is
 *       {@code AcctSvcrRef} (else {@code NtryRef}), order id is {@code EndToEndId} (else {@code PmtInfId}),
 *       date is {@code ValDt} (else {@code BookgDt}). Entries without an order id are rejected.</li>
 * </ul>
 */
@Component
public class SettlementParser {

    public static final int MAX_LINES = 50_000;

    public List<SettlementLine> parseCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            throw new IllegalArgumentException("Settlement file is empty");
        }
        String[] rows = csv.strip().split("\\R");
        List<String> header = split(rows[0]).stream().map(h -> h.strip().toLowerCase(Locale.ROOT)).toList();
        for (String required : List.of("reference", "orderid", "amount", "currency", "date")) {
            if (!header.contains(required)) {
                throw new IllegalArgumentException("CSV header must contain: reference, orderId, amount, currency, date");
            }
        }
        if (rows.length - 1 > MAX_LINES) {
            throw new IllegalArgumentException("Settlement file has more than " + MAX_LINES + " lines");
        }
        List<SettlementLine> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 1; i < rows.length; i++) {
            if (rows[i].isBlank()) {
                continue;
            }
            List<String> cells = split(rows[i]);
            try {
                String reference = require(cell(cells, header, "reference"), "reference");
                String type = cell(cells, header, "type");
                SettlementLine line = line(reference, cell(cells, header, "orderid"), cell(cells, header, "amount"),
                        cell(cells, header, "currency"), cell(cells, header, "date"),
                        type == null || type.isBlank() ? TransactionEventType.SETTLEMENT : eventType(type),
                        cell(cells, header, "gateway"));
                if (!seen.add(line.reference())) {
                    throw new IllegalArgumentException("duplicate reference " + line.reference());
                }
                lines.add(line);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Line " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Settlement file has no data rows");
        }
        return lines;
    }

    public List<SettlementLine> parseCamt053(InputStream xml) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        List<SettlementLine> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String ntryRef = null, acctSvcrRef = null, endToEnd = null, pmtInf = null, ccy = null, amount = null,
                indicator = null, valDt = null, bookgDt = null;
        boolean inEntry = false;
        int entryNo = 0;
        java.util.ArrayDeque<String> path = new java.util.ArrayDeque<>();
        StringBuilder text = new StringBuilder();
        try {
            XMLStreamReader r = factory.createXMLStreamReader(xml);
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String name = r.getLocalName();
                    String parent = path.peek();
                    path.push(name);
                    text.setLength(0);
                    if ("Ntry".equals(name)) {
                        inEntry = true;
                        entryNo++;
                        ntryRef = acctSvcrRef = endToEnd = pmtInf = ccy = amount = indicator = valDt = bookgDt = null;
                    } else if (inEntry && "Amt".equals(name) && "Ntry".equals(parent)) {
                        ccy = r.getAttributeValue(null, "Ccy");
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS) {
                    text.append(r.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String name = r.getLocalName();
                    String value = text.toString().strip();
                    text.setLength(0);
                    path.pop();
                    String parent = path.peek();
                    if (!inEntry) {
                        continue;
                    }
                    switch (name) {
                        case "Amt" -> { if ("Ntry".equals(parent)) amount = value; }
                        case "NtryRef" -> { if ("Ntry".equals(parent)) ntryRef = value; }
                        case "AcctSvcrRef" -> { if (acctSvcrRef == null && !value.isEmpty()) acctSvcrRef = value; }
                        case "EndToEndId" -> { if (endToEnd == null && !value.isEmpty()) endToEnd = value; }
                        case "PmtInfId" -> { if (pmtInf == null && !value.isEmpty()) pmtInf = value; }
                        case "CdtDbtInd" -> { if ("Ntry".equals(parent)) indicator = value; }
                        case "Dt", "DtTm" -> {
                            if ("ValDt".equals(parent)) valDt = value;
                            else if ("BookgDt".equals(parent)) bookgDt = value;
                        }
                        case "Ntry" -> {
                            inEntry = false;
                            try {
                                String reference = acctSvcrRef != null ? acctSvcrRef : ntryRef;
                                String orderId = endToEnd != null && !"NOTPROVIDED".equalsIgnoreCase(endToEnd) ? endToEnd : pmtInf;
                                TransactionEventType type = "DBIT".equalsIgnoreCase(indicator)
                                        ? TransactionEventType.FEE : TransactionEventType.SETTLEMENT;
                                SettlementLine line = line(require(reference, "AcctSvcrRef/NtryRef"), orderId, amount, ccy,
                                        valDt != null ? valDt : bookgDt, type, null);
                                if (!seen.add(line.reference())) {
                                    throw new IllegalArgumentException("duplicate reference " + line.reference());
                                }
                                lines.add(line);
                            } catch (RuntimeException e) {
                                throw new IllegalArgumentException("Entry " + entryNo + ": " + e.getMessage(), e);
                            }
                            if (lines.size() > MAX_LINES) {
                                throw new IllegalArgumentException("Settlement file has more than " + MAX_LINES + " entries");
                            }
                        }
                        default -> { }
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw new IllegalArgumentException("Invalid CAMT.053 XML: " + e.getMessage(), e);
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("CAMT.053 file has no Ntry entries");
        }
        return lines;
    }

    private static SettlementLine line(String reference, String orderId, String amount, String currency, String date,
                                       TransactionEventType type, String gateway) {
        require(orderId, "orderId");
        require(amount, "amount");
        require(currency, "currency");
        require(date, "date");
        BigDecimal value;
        try {
            value = new BigDecimal(amount.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("amount is not a number: " + amount);
        }
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive (type carries the direction)");
        }
        Money money = Money.of(value, currency); // rejects unknown currency and sub-minor-unit precision
        return new SettlementLine(reference.strip(), orderId.strip(), money.amount(), money.currencyCode(),
                instant(date.strip()), type, gateway == null || gateway.isBlank() ? null : gateway.strip());
    }

    private static Instant instant(String date) {
        try {
            if (date.length() <= 10) {
                return LocalDate.parse(date).atStartOfDay().toInstant(ZoneOffset.UTC);
            }
            if (date.endsWith("Z") || date.matches(".*[+-]\\d{2}:\\d{2}$")) {
                return java.time.OffsetDateTime.parse(date).toInstant();
            }
            return java.time.LocalDateTime.parse(date).toInstant(ZoneOffset.UTC);
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("date is not ISO-8601: " + date);
        }
    }

    private static TransactionEventType eventType(String value) {
        TransactionEventType type;
        try {
            type = TransactionEventType.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("type must be SETTLEMENT or FEE: " + value);
        }
        if (type != TransactionEventType.SETTLEMENT && type != TransactionEventType.FEE) {
            throw new IllegalArgumentException("type must be SETTLEMENT or FEE: " + value);
        }
        return type;
    }

    private static String require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static String cell(List<String> cells, List<String> header, String column) {
        int idx = header.indexOf(column);
        return idx >= 0 && idx < cells.size() ? cells.get(idx).strip() : null;
    }

    /** Comma split with double-quote support ("" inside quotes is a literal quote). */
    private static List<String> split(String row) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < row.length(); i++) {
            char c = row.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < row.length() && row.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }
}
