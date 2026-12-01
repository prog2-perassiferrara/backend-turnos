package com.prog2.appointment.reservation.infrastructure.persistence.adapter;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

/** Abre la unidad SQL y deja que el adaptador reciba el resultado después del commit. */
@Component
public class ReservationTransactions {
    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 10)
    public <T> T write(Supplier<T> operation) {
        return operation.get();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public <T> T read(Supplier<T> operation) {
        return operation.get();
    }
}
