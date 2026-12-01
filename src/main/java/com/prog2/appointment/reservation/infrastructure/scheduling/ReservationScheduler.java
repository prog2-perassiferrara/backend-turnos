package com.prog2.appointment.reservation.infrastructure.scheduling;

import com.prog2.appointment.reservation.domain.ports.in.PublishPendingPhonesUseCase;
import com.prog2.appointment.reservation.domain.ports.in.RecoverReservationProcessesUseCase;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionsListener;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Dispara las tareas periódicas de reservas. Si una vuelta falla, Spring la registra y sigue con la próxima. */
@Component
@RequiredArgsConstructor
public class ReservationScheduler {
    private final PublishPendingPhonesUseCase phones;
    private final RecoverReservationProcessesUseCase recovery;
    private final KafkaListenerEndpointRegistry listeners;

    @Scheduled(fixedDelayString = "${app.reservation.outbox-interval}")
    public void publishPhones() {
        phones.publishPending();
    }

    @Scheduled(fixedDelayString = "${app.reservation.recovery-interval}",
            initialDelayString = "${app.reservation.recovery-interval}")
    public void recover() {
        restartListener();
        recovery.recoverPending();
    }

    /** El listener se detiene si no pudo guardar un evento. Al volver, Kafka lo entrega otra vez. */
    private void restartListener() {
        var listener = listeners.getListenerContainer(ReservationActionsListener.ID);
        if (listener != null && !listener.isRunning()) listener.start();
    }
}
