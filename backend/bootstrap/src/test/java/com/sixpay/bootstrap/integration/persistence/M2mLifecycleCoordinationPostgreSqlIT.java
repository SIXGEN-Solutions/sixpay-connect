package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.application.service.M2mLifecycleCoordinationService;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mLifecycleCoordinationAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = M2mLifecycleCoordinationPostgreSqlIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.flyway.enabled=true", "spring.flyway.schemas=sixpay",
                "spring.flyway.default-schema=sixpay", "spring.flyway.locations=classpath:db/migration",
                "spring.flyway.out-of-order=true", "spring.jpa.hibernate.ddl-auto=none"})
@Testcontainers
class M2mLifecycleCoordinationPostgreSqlIT {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
        @Bean M2mLifecycleCoordinationService coordination(JdbcTemplate jdbc) {
            return new M2mLifecycleCoordinationService(new JdbcM2mLifecycleCoordinationAdapter(jdbc));
        }
    }
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_d12").withUsername("sixpay").withPassword("sixpay-test");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()+"?currentSchema=sixpay");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.schema", () -> "sixpay");
    }
    @Autowired M2mLifecycleCoordinationService service;
    @Autowired JdbcTemplate jdbc;
    static String unique() { return UUID.randomUUID().toString(); }
    Operation reserve(String client, Kind kind) { return service.reserve(client,"P",unique(),"admin",kind).orElseThrow(); }
    @Test void migrationAndPersistentCas() {
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sixpay.flyway_schema_history WHERE version='808' AND success", Integer.class));
        String client=unique(); var op=reserve(client,Kind.PROVISIONING);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ACTIVATION).isEmpty());
        var active=service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        assertEquals(active,service.find(op.id()).orElseThrow());
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT));
        service.transition(op.id(),1,State.IN_FLIGHT,State.COMPLETED);
        assertEquals(State.COMPLETED,service.find(op.id()).orElseThrow().state());
        assertTrue(service.reserve(client,"P",op.correlation(),"admin",Kind.ACTIVATION).isEmpty());
        assertTrue(service.reserve(client,"OTHER",unique(),"admin",Kind.ACTIVATION).isEmpty());
        reserve(client,Kind.ACTIVATION);
    }
    @Test void unresolvedRetainsExclusivity() {
        String client=unique(); var op=reserve(client,Kind.ROTATION);
        service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        service.transition(op.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ENTITLEMENTS).isEmpty());
        reserve(unique(),Kind.ENTITLEMENTS);
    }
    @Test void revocationCanReserveWhileOrdinaryOperationIsInFlight() {
        String client=unique(); var op=reserve(client,Kind.ACTIVATION);
        service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        var revoke=reserve(client,Kind.REVOCATION);
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),1,State.IN_FLIGHT,State.COMPLETED));
        service.transition(op.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        service.transition(revoke.id(),0,State.RESERVED,State.IN_FLIGHT);
        service.transition(revoke.id(),1,State.IN_FLIGHT,State.COMPLETED);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ROTATION).isEmpty());
    }
    @Test void concurrentDifferentKindsOnlyOneWins() throws Exception {
        String client=unique(); var ready=new CountDownLatch(2); var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{ready.countDown(); if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier"); return service.reserve(client,"P",unique(),"admin",Kind.ACTIVATION).isPresent();});
            var b=pool.submit(()->{ready.countDown(); if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier"); return service.reserve(client,"P",unique(),"admin",Kind.ROTATION).isPresent();});
            try { assertTrue(ready.await(10,TimeUnit.SECONDS)); } finally { start.countDown(); }
            assertNotEquals(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        }
    }
}
