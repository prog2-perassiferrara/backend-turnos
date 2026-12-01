package com.prog2.appointment.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** La migración conserva los procesos existentes y traduce las fases retiradas. */
@Testcontainers
class ReservationMigrationTests {
    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.8").withPassword("fictional-migration");

    @Test
    void v13TranslatesTheRemovedPhasesWithoutLosingData() {
        var source = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        var jdbc = new JdbcTemplate(source);
        Flyway.configure().dataSource(source).target("12").load().migrate();
        int owner = 1;
        for (var phase : new String[] {"CONFIRMATION_PENDING", "RECONCILIATION_REQUIRED", "WAITING_FOR_PHONE"}) {
            insertUser(jdbc, owner);
            jdbc.update("INSERT INTO reservation_process (id, owner_id, professional_id, appointment_date, start_time,"
                    + " patient_first_name, patient_last_name, phase, hold_id, central_process_id, expires_at, version,"
                    + " write_id, created_at, updated_at) VALUES (?,?,15,'2026-11-02','09:00','Pa','Fi',?,?,?,NOW(6),3,"
                    + "'w',NOW(6),NOW(6))", "p" + owner, owner, phase, "h" + owner, "c" + owner);
            owner++;
        }
        Flyway.configure().dataSource(source).load().migrate();
        assertThat(jdbc.queryForList("SELECT phase FROM reservation_process ORDER BY id", String.class))
                .containsExactly("HELD", "HELD", "WAITING_FOR_PHONE");
        assertThat(jdbc.queryForList("SELECT hold_id FROM reservation_process ORDER BY id", String.class))
                .containsExactly("h1", "h2", "h3");
        assertThat(jdbc.queryForList("SELECT write_id FROM reservation_process", String.class)).containsOnly("w");
    }

    private static void insertUser(JdbcTemplate jdbc, int id) {
        jdbc.update("INSERT INTO app_user (id, login, email, first_name, last_name, password_hash, activated,"
                + " lang_key, created_at, last_modified_at)"
                + " VALUES (?,?,?,'Pa','Fi','hash',TRUE,'es',NOW(6),NOW(6))", id, "u" + id, "u" + id + "@example.test");
    }
}
