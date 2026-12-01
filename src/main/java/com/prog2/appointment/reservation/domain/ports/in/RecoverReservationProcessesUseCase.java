package com.prog2.appointment.reservation.domain.ports.in;

/** CU-09. Pone al día los procesos que quedaron sin avanzar. */
public interface RecoverReservationProcessesUseCase {
    void recoverPending();
}
