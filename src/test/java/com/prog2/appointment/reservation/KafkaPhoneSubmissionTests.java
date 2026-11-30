package com.prog2.appointment.reservation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.infrastructure.messaging.KafkaPhoneSubmissionAdapter;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationKafkaChannel;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;

class KafkaPhoneSubmissionTests {
    @Test
    void expiryPreventsAccessToTheTransport() {
        var phone = SubmitReservationPhoneTests.submission();
        var template = mock(KafkaTemplate.class);
        var producer = new KafkaPhoneSubmissionAdapter(template,
                new ReservationKafkaChannel.PhoneDestination("fictional:9092", "phone", phone.event().groupId()),
                JsonMapper.builder().build(), Clock.fixed(phone.expiresAt(), ZoneOffset.UTC), Duration.ofMillis(100));
        assertThatThrownBy(() -> producer.publish(phone)).isInstanceOf(ReservationGatewayException.class);
        verifyNoInteractions(template);
    }

    @Test
    void aForeignDestinationCannotPublish() {
        var phone = SubmitReservationPhoneTests.submission();
        var template = mock(KafkaTemplate.class);
        var producer = new KafkaPhoneSubmissionAdapter(template,
                new ReservationKafkaChannel.PhoneDestination("fictional:9092", "phone", "foreign-group"),
                JsonMapper.builder().build(), Clock.fixed(ReservationProcessTests.NOW, ZoneOffset.UTC), Duration.ofMillis(100));
        assertThatThrownBy(() -> producer.publish(phone)).isInstanceOf(ReservationGatewayException.class);
        verifyNoInteractions(template);
    }
}
