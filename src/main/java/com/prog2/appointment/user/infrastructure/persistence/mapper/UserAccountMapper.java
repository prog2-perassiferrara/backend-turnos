package com.prog2.appointment.user.infrastructure.persistence.mapper;

import org.springframework.stereotype.Component;
import com.prog2.appointment.user.domain.model.UserAccount;
import com.prog2.appointment.user.domain.model.UserProfile;
import com.prog2.appointment.user.infrastructure.persistence.entity.UserAccountEntity;
import com.prog2.appointment.user.domain.model.RegistrationData;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Traduce entre el dominio y la entidad de cuentas. Lee dentro de la transacción para no exponer colecciones LAZY. */
@Component
public final class UserAccountMapper {
    public UserAccount toDomain(UserAccountEntity entity) {
        return new UserAccount(entity.getId(), entity.getPasswordHash(),
                entity.isActivated(), entity.getAuthorities());
    }
    /** @return perfil propio sin datos de autenticación */
    public UserProfile toProfile(UserAccountEntity entity) {
        return new UserProfile(entity.getId(), entity.getFirstName(), entity.getLastName(), entity.isActivated());
    }

    /**
     * Arma la cuenta nueva: activa, con rol de usuario y auditoría. Estos campos los decide el backend.
     *
     * @param data perfil validado y normalizado
     * @param passwordHash contraseña protegida antes de abrir la transacción
     * @param now instante UTC del reloj inyectado
     */
    public UserAccountEntity toEntity(RegistrationData data, String passwordHash, Instant now) {
        var entity = new UserAccountEntity();
        entity.setLogin(data.login());
        entity.setEmail(data.email());
        entity.setFirstName(data.firstName());
        entity.setLastName(data.lastName());
        entity.setImageUrl(data.imageUrl());
        entity.setLangKey(data.langKey());
        entity.setPasswordHash(passwordHash);
        entity.setActivated(true);
        entity.setCreatedAt(now);
        entity.setLastModifiedAt(now);
        // Login y correo pueden coincidir: el conjunto guarda uno solo.
        entity.setIdentifiers(new HashSet<>(List.of(data.login(), data.email())));
        entity.setAuthorities(new HashSet<>(Set.of("ROLE_USER")));
        return entity;
    }
}
