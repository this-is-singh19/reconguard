package io.reconguard.ingestion.settlement;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.common.multitenancy.TenantContext;
import io.reconguard.ingestion.producer.TransactionProducer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** G2.4: settlement file parsing (CSV + CAMT.053) and publication as SETTLEMENT / FEE events. */
class SettlementImportTest {

    private final SettlementParser parser = new SettlementParser();

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static final String CSV = """
            reference,orderId,amount,currency,date,type,gateway
            S-1,order-1,97.00,USD,2026-03-02,SETTLEMENT,stripe
            S-2,order-1,3.00,USD,2026-03-02,FEE,stripe
            "S-3",order-2,1200,JPY,2026-03-02T10:00:00Z,,
            """;

    @Test
    void parsesCsvIncludingQuotesDefaultsAndMinorUnits() {
        List<SettlementLine> lines = parser.parseCsv(CSV);
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).type()).isEqualTo(TransactionEventType.SETTLEMENT);
        assertThat(lines.get(0).amount()).isEqualByComparingTo("97.00");
        assertThat(lines.get(0).gateway()).isEqualTo("stripe");
        assertThat(lines.get(1).type()).isEqualTo(TransactionEventType.FEE);
        assertThat(lines.get(2).reference()).isEqualTo("S-3");
        assertThat(lines.get(2).type()).isEqualTo(TransactionEventType.SETTLEMENT);
        assertThat(lines.get(2).currency()).isEqualTo("JPY");
    }

    @Test
    void csvRejectsBadRowsWithLineNumber() {
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount,currency,date\nS-1,o1,abc,USD,2026-03-02"))
                .hasMessageContaining("Line 2").hasMessageContaining("not a number");
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount,currency,date\nS-1,o1,1.005,USD,2026-03-02"))
                .hasMessageContaining("Line 2");
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount,currency,date\nS-1,o1,1.00,XYZ,2026-03-02"))
                .hasMessageContaining("Line 2");
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount,currency,date\nS-1,o1,-1.00,USD,2026-03-02"))
                .hasMessageContaining("positive");
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount,currency,date\nS-1,o1,1.00,USD,2026-03-02\nS-1,o2,1.00,USD,2026-03-02"))
                .hasMessageContaining("duplicate reference");
        assertThatThrownBy(() -> parser.parseCsv("reference,orderId,amount\nS-1,o1,1"))
                .hasMessageContaining("header");
        assertThatThrownBy(() -> parser.parseCsv(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    private static final String CAMT = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
              <BkToCstmrStmt><Stmt>
                <Ntry>
                  <NtryRef>N1</NtryRef>
                  <Amt Ccy="EUR">97.00</Amt>
                  <CdtDbtInd>CRDT</CdtDbtInd>
                  <BookgDt><Dt>2026-03-02</Dt></BookgDt>
                  <ValDt><Dt>2026-03-03</Dt></ValDt>
                  <AcctSvcrRef>BANK-REF-1</AcctSvcrRef>
                  <NtryDtls><TxDtls>
                    <Refs><EndToEndId>order-1</EndToEndId></Refs>
                    <Amt Ccy="EUR">97.00</Amt>
                  </TxDtls></NtryDtls>
                </Ntry>
                <Ntry>
                  <Amt Ccy="EUR">3.00</Amt>
                  <CdtDbtInd>DBIT</CdtDbtInd>
                  <BookgDt><Dt>2026-03-02</Dt></BookgDt>
                  <NtryRef>N2</NtryRef>
                  <NtryDtls><TxDtls><Refs><PmtInfId>order-1</PmtInfId></Refs></TxDtls></NtryDtls>
                </Ntry>
              </Stmt></BkToCstmrStmt>
            </Document>
            """;

    @Test
    void parsesCamt053CreditsAsSettlementAndDebitsAsFee() {
        List<SettlementLine> lines = parser.parseCamt053(new ByteArrayInputStream(CAMT.getBytes(StandardCharsets.UTF_8)));
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).reference()).isEqualTo("BANK-REF-1");
        assertThat(lines.get(0).orderId()).isEqualTo("order-1");
        assertThat(lines.get(0).type()).isEqualTo(TransactionEventType.SETTLEMENT);
        assertThat(lines.get(0).valueDate().toString()).isEqualTo("2026-03-03T00:00:00Z");
        assertThat(lines.get(0).amount()).isEqualByComparingTo("97.00");
        assertThat(lines.get(0).currency()).isEqualTo("EUR");
        assertThat(lines.get(1).reference()).isEqualTo("N2");
        assertThat(lines.get(1).type()).isEqualTo(TransactionEventType.FEE);
        assertThat(lines.get(1).orderId()).isEqualTo("order-1");
    }

    @Test
    void camtRejectsMalformedAndEntriesWithoutOrderReference() {
        assertThatThrownBy(() -> parser.parseCamt053(new ByteArrayInputStream("<a><b></a>".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);
        String noOrder = "<Document><Ntry><NtryRef>N</NtryRef><Amt Ccy=\"EUR\">1.00</Amt><CdtDbtInd>CRDT</CdtDbtInd>"
                + "<ValDt><Dt>2026-03-03</Dt></ValDt></Ntry></Document>";
        assertThatThrownBy(() -> parser.parseCamt053(new ByteArrayInputStream(noOrder.getBytes(StandardCharsets.UTF_8))))
                .hasMessageContaining("Entry 1").hasMessageContaining("orderId");
    }

    @Test
    void camtIgnoresExternalEntities() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE d [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><Document><Ntry><NtryRef>&x;</NtryRef></Ntry></Document>";
        assertThatThrownBy(() -> parser.parseCamt053(new ByteArrayInputStream(xxe.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void controllerPublishesSettlementAndFeeEventsKeyedByOrderWithStableIds() {
        TransactionProducer producer = mock(TransactionProducer.class);
        SettlementImportController controller = new SettlementImportController(parser, producer);
        TenantContext.setTenantId("tenant-a");

        var response = controller.importCsv("idem-1", CSV);

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        ArgumentCaptor<TransactionEvent> sent = ArgumentCaptor.forClass(TransactionEvent.class);
        verify(producer, times(3)).sendTransactionEvent(sent.capture());
        TransactionEvent first = sent.getAllValues().get(0);
        assertThat(first.tenantId()).isEqualTo("tenant-a");
        assertThat(first.orderId()).isEqualTo("order-1");
        assertThat(first.type()).isEqualTo(TransactionEventType.SETTLEMENT);
        assertThat(first.transactionId()).startsWith("stl-").hasSize(44);
        assertThat(first.messageId()).isEqualTo("idem-1:" + first.transactionId());
        assertThat(sent.getAllValues().get(1).type()).isEqualTo(TransactionEventType.FEE);

        // same file again: identical ids, so the engine inbox drops them
        TransactionProducer producer2 = mock(TransactionProducer.class);
        new SettlementImportController(parser, producer2).importCsv("idem-1", CSV);
        ArgumentCaptor<TransactionEvent> again = ArgumentCaptor.forClass(TransactionEvent.class);
        verify(producer2, times(3)).sendTransactionEvent(again.capture());
        assertThat(again.getAllValues()).extracting(TransactionEvent::transactionId)
                .containsExactlyElementsOf(sent.getAllValues().stream().map(TransactionEvent::transactionId).toList());
    }

    @Test
    void invalidFilePublishesNothing() {
        TransactionProducer producer = mock(TransactionProducer.class);
        TenantContext.setTenantId("tenant-a");
        assertThatThrownBy(() -> new SettlementImportController(parser, producer)
                .importCsv("k", "reference,orderId,amount,currency,date\nS-1,o1,1.00,USD,2026-03-02\nS-2,o1,bad,USD,2026-03-02"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(producer, never()).sendTransactionEvent(any());
    }

    @Test
    void transactionIdsDifferPerTenant() {
        assertThat(SettlementImportController.transactionId("a", "R1")).isNotEqualTo(SettlementImportController.transactionId("b", "R1"));
    }
}
