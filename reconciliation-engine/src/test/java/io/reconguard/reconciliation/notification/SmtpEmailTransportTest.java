package io.reconguard.reconciliation.notification;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** G5.7: SMTP transport and the email channel subject, with a mocked JavaMailSender. */
class SmtpEmailTransportTest {

    @Test
    void sendsPlainTextMailToRecipientsWithSubjectAndBody() {
        JavaMailSender sender = mock(JavaMailSender.class);
        var transport = new SmtpEmailTransport(sender, "ops@reconguard.test");

        transport.send(List.of("a@b.c", "d@e.f"), "[ReconGuard][ANOMALY][HIGH] spike", "burst of 12 legs");

        ArgumentCaptor<SimpleMailMessage> cap = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(cap.capture());
        SimpleMailMessage msg = cap.getValue();
        assertThat(msg.getFrom()).isEqualTo("ops@reconguard.test");
        assertThat(msg.getTo()).containsExactly("a@b.c", "d@e.f");
        assertThat(msg.getSubject()).isEqualTo("[ReconGuard][ANOMALY][HIGH] spike");
        assertThat(msg.getText()).isEqualTo("burst of 12 legs");
    }

    @Test
    void transportFailurePropagatesSoDispatcherCanRetry() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new org.springframework.mail.MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        var transport = new SmtpEmailTransport(sender, "ops@reconguard.test");

        assertThatThrownBy(() -> transport.send(List.of("a@b.c"), "s", "b"))
                .isInstanceOf(org.springframework.mail.MailSendException.class);
    }

    @Test
    void channelSubjectCarriesKindAndSeverityAndReachesTransport() throws Exception {
        EmailTransport transport = mock(EmailTransport.class);
        var event = new NotificationEvent("t1", NotificationEvent.Kind.DLQ_GROWTH, "CRITICAL", "DLQ grew",
                "7 new dead letters", Instant.parse("2026-01-01T00:00:00Z"));
        var cfg = new NotificationConfig(null, List.of("ops@x.y"), null, null, null);

        new EmailChannel(transport).send(event, cfg);

        verify(transport).send(List.of("ops@x.y"), "[ReconGuard][DLQ_GROWTH][CRITICAL] DLQ grew", "7 new dead letters");
    }

    @Test
    void channelFailurePropagatesFromTransport() throws Exception {
        EmailTransport transport = mock(EmailTransport.class);
        doThrow(new RuntimeException("smtp down")).when(transport).send(any(), any(), any());
        var event = new NotificationEvent("t1", NotificationEvent.Kind.ANOMALY, "HIGH", "t", "m",
                Instant.parse("2026-01-01T00:00:00Z"));
        var cfg = new NotificationConfig(null, List.of("ops@x.y"), null, null, null);

        assertThatThrownBy(() -> new EmailChannel(transport).send(event, cfg)).hasMessage("smtp down");
    }
}
