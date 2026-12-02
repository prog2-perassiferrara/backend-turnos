package com.prog2.appointment.user.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import com.prog2.appointment.user.domain.exception.UserAccountUnavailableException;
import com.prog2.appointment.user.domain.exception.UserIdentifierAlreadyUsedException;
import com.prog2.appointment.user.domain.model.RegistrationData;
import com.prog2.appointment.user.domain.model.UserAccount;
import com.prog2.appointment.user.domain.model.UserProfile;
import com.prog2.appointment.user.domain.ports.out.UserAccountRepository;
import com.prog2.appointment.user.infrastructure.persistence.mapper.UserAccountMapper;
import com.prog2.appointment.user.infrastructure.persistence.repository.JpaUserAccountRepository;

/**
 * Adapter/Repository: traduce errores técnicos sin propagar SQL ni datos privados.
 * Cada llamada al repositorio Spring Data es su propia transacción corta; como ocurre dentro del try,
 * también se traducen la falta de conexión y los fallos de commit.
 */
@Component
@RequiredArgsConstructor
public final class JpaUserAccountAdapter implements UserAccountRepository {
    private final JpaUserAccountRepository repository;
    private final UserAccountMapper mapper;
    private final Clock clock;

    @Override
    public void createActiveUser(RegistrationData data, String passwordHash) {
        try {
            repository.saveAndFlush(mapper.toEntity(data, passwordHash, clock.instant()));
        } catch (DataAccessException | TransactionException failure) {
            if (isDuplicateIdentifier(failure)) {
                throw new UserIdentifierAlreadyUsedException();
            }
            throw new UserAccountUnavailableException();
        }
    }

    @Override
    public Optional<UserAccount> findByIdentifier(String normalizedIdentifier) {
        try {
            return repository.findByIdentifier(normalizedIdentifier).map(mapper::toDomain);
        } catch (DataAccessException | TransactionException _) {
            throw new UserAccountUnavailableException();
        }
    }

    @Override
    public Optional<UserProfile> findProfileById(long id) {
        try { return repository.findById(id).map(mapper::toProfile); }
        catch (DataAccessException | TransactionException _) { throw new UserAccountUnavailableException(); }
    }

    private static boolean isDuplicateIdentifier(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // Inspección de tipo en la frontera SQL: el código MySQL evita decidir por texto sensible.
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062) {
                return true;
            }
        }
        return false;
    }
}
