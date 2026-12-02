package com.prog2.appointment.reservation.infrastructure.messaging.mapper;

import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.infrastructure.messaging.dto.PhoneSubmissionEvent;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Arma el evento AdditionalInformationSubmitted del contrato v1 a partir del teléfono guardado. */
@Component
public class PhoneSubmissionEventMapper {
    public PhoneSubmissionEvent toEvent(PhoneSubmission phone, String groupId) {
        return new PhoneSubmissionEvent(phone.id().toString(), "AdditionalInformationSubmitted", groupId,
                phone.centralProcessId(), phone.holdId(), phone.requestEventId(),
                Map.of("phoneNumber", phone.phoneNumber()), phone.occurredAt(), 1);
    }
}
