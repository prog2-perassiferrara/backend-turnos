package com.prog2.appointment.reservation.domain.model;

import static com.prog2.appointment.reservation.domain.enums.ReservationPhase.*;

import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationActionType;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.Builder;

/**
 * Proceso de reserva de un usuario y sus transiciones. Es inmutable: cada transición devuelve otro
 * proceso, o el mismo si el cambio no corresponde a la fase actual. Un estado final no retrocede, salvo
 * una reserva confirmada que se cancela.
 */
@Builder(toBuilder = true)
public record ReservationProcess(
        UUID id,
        ReservationPatient patient,
        ReservationSelection selection,
        ReservationPhase phase,
        HoldDetails hold,
        String requestEventId,
        Long reservationId,
        String reasonCode,
        Instant closedAt,
        ProfessionalName professionalName) {

    private static final String HOLD_EXPIRED = ReservationFailure.HOLD_EXPIRED.name();

    /** Margen después del vencimiento para recibir un resultado que ya estaba en camino. */
    private static final Duration EXPIRATION_GRACE = Duration.ofMinutes(1);

    public ReservationProcess {
        Objects.requireNonNull(id);
        Objects.requireNonNull(patient);
        Objects.requireNonNull(selection);
        Objects.requireNonNull(phase);
    }

    /** Intención inicial, que se guarda antes de llamar a cátedra. */
    public static ReservationProcess begin(
            StartReservationRequest request, ReservationPatient patient, ProfessionalName professionalName) {
        return builder()
                        .id(request.requestId())
                        .patient(patient)
                        .selection(request.selection())
                        .phase(HOLD_PENDING)
                        .professionalName(professionalName)
                        .build();
    }

    public boolean belongsTo(long ownerId) {
        return patient.ownerId() == ownerId;
    }

    /** @return si el pedido repite esta misma reserva del mismo usuario */
    public boolean matches(long ownerId, StartReservationRequest request) {
        return belongsTo(ownerId) && id.equals(request.requestId()) && selection.equals(request.selection());
    }

    public ReservationProcess acceptHold(HoldDetails value) {
        return phase == HOLD_PENDING ? toBuilder().hold(value).phase(HELD).build() : this;
    }

    /** Cátedra aceptó la confirmación inicial. Si Kafka ya pidió el teléfono, se conserva ese avance. */
    public ReservationProcess acceptConfirmation() {
        return phase == HELD ? moveTo(WAITING_FOR_REQUEST, null, null) : this;
    }

    /** Cierra un proceso que todavía no pidió teléfono, por un rechazo o por perder la respuesta del hold. */
    public ReservationProcess fail(ReservationFailure failure, Instant now) {
        if (phase != HOLD_PENDING && phase != HELD) return this;
        return moveTo(failure == ReservationFailure.HOLD_EXPIRED ? EXPIRED : FAILED, failure.name(), now);
    }

    /** @return si cátedra pidió el teléfono y todavía hay plazo para enviarlo */
    public boolean canSubmitPhone(Instant now) {
        return phase == WAITING_FOR_PHONE && now.isBefore(hold.expiresAt());
    }

    public ReservationProcess queuePhone() {
        return moveTo(PHONE_QUEUED, null, null);
    }

    /** Kafka recibió el teléfono. No significa que la reserva esté confirmada. */
    public ReservationProcess phonePublished() {
        return phase == PHONE_QUEUED ? moveTo(WAITING_FOR_RESULT, null, null) : this;
    }

    /** Aplica un evento de cátedra si pertenece a este proceso y no contradice un cierre. */
    public ReservationProcess apply(ReservationAction action, Instant now) {
        if (!accepts(action)) return this;
        return switch (action.type()) {
            case PHONE_REQUESTED -> requestPhone(action.correlation().eventId());
            case PHONE_REJECTED -> moveTo(WAITING_FOR_PHONE, "PHONE_REJECTED", null);
            case EXPIRED -> moveTo(EXPIRED, HOLD_EXPIRED, now);
            case INVALID -> moveTo(FAILED, "PROCESS_INVALID", now);
            case CONFIRMED -> close(CONFIRMED, action.reservationId(), null, now);
            case CANCELLED -> close(CANCELLED, action.reservationId(), null, now);
            case OTHER -> this;
        };
    }

    private boolean accepts(ReservationAction action) {
        var correlation = action.correlation();
        boolean sameHold = hold != null && hold.centralProcessId().equals(correlation.centralProcessId())
                && hold.holdId().equals(correlation.holdId());
        boolean sameSlot = action.selection() == null || selection.equals(action.selection());
        boolean sameRequest = action.type() == ReservationActionType.PHONE_REQUESTED || requestEventId == null
                || requestEventId.equals(correlation.requestEventId());
        boolean sameReservation = reservationId == null || reservationId.equals(action.reservationId());
        boolean open = !phase.isFinal()
                || phase == CONFIRMED && action.type() == ReservationActionType.CANCELLED && sameReservation;
        return sameHold && sameSlot && sameRequest && open;
    }

    private ReservationProcess requestPhone(String eventId) {
        return phase == HELD || phase == WAITING_FOR_REQUEST
                ? toBuilder().phase(WAITING_FOR_PHONE).requestEventId(eventId).reasonCode(null).build() : this;
    }

    /** Aplica lo que informa REST. Sirve cuando se perdió una respuesta o un evento. */
    public ReservationProcess reconcile(CentralAppointment evidence, Instant now) {
        boolean open = !phase.isFinal()
                || phase == CONFIRMED && evidence.state() == CentralAppointmentState.CANCELLED;
        if (!open || !evidence.belongsTo(this)) return this;
        return switch (evidence.state()) {
            case PHONE_PENDING -> acceptConfirmation();
            case CONFIRMED -> close(CONFIRMED, evidence.reservationId(), null, now);
            case CANCELLED -> close(CANCELLED, evidence.reservationId(), null, now);
            case FAILED -> closeFailed(evidence.reservationId(), now);
        };
    }

    /** REST informa FAILED también cuando venció el hold: el plazo distingue un caso del otro. */
    private ReservationProcess closeFailed(long reservation, Instant now) {
        return now.isBefore(hold.expiresAt())
                ? close(FAILED, reservation, "CENTRAL_PROCESS_FAILED", now)
                : close(EXPIRED, reservation, HOLD_EXPIRED, now);
    }

    /** Vence un hold que no tuvo otro resultado dentro del plazo. */
    public ReservationProcess expireIfOverdue(Instant now) {
        boolean overdue = hold != null && now.isAfter(hold.expiresAt().plus(EXPIRATION_GRACE));
        return overdue && !phase.isFinal() ? moveTo(EXPIRED, HOLD_EXPIRED, now) : this;
    }

    public ReservationProcess cancel(Instant now) {
        return phase == CONFIRMED ? moveTo(CANCELLED, null, now) : this;
    }

    private ReservationProcess moveTo(ReservationPhase next, String reason, Instant closed) {
        return toBuilder().phase(next).reasonCode(reason).closedAt(closed).build();
    }

    private ReservationProcess close(ReservationPhase next, Long reservation, String reason, Instant now) {
        return moveTo(next, reason, now).toBuilder().reservationId(reservation).build();
    }

    @Override
    public String toString() {
        return "ReservationProcess[id=" + id + ", phase=" + phase + "]";
    }
}
