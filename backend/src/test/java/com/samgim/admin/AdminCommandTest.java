package com.samgim.admin;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 관리자가 하나도 없는 DB가 필요해 따로 띄우고, 명령이 쓰는 것과 같은 구성으로 접속한다. */
class AdminCommandTest {
    private static final String PASSWORD = "sixteen-chars-ok";
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static ConfigurableApplicationContext context;
    private static JdbcClient jdbc;
    private static AdminCommand command;

    @BeforeAll
    static void start() {
        POSTGRES.start();
        context = new SpringApplicationBuilder(AdminCommand.Database.class)
                .web(WebApplicationType.NONE)
                .run("--DB_URL=" + POSTGRES.getJdbcUrl(), "--DB_USERNAME=" + POSTGRES.getUsername(),
                        "--DB_PASSWORD=" + POSTGRES.getPassword());
        jdbc = context.getBean(JdbcClient.class);
        command = new AdminCommand(jdbc, context.getBean(PlatformTransactionManager.class));
    }

    @AfterAll
    static void stop() {
        context.close();
        POSTGRES.stop();
    }

    @BeforeEach
    void removeAdmins() {
        jdbc.sql("DELETE FROM auth_sessions").update();
        jdbc.sql("DELETE FROM users WHERE role = 'ADMIN'").update();
    }

    /** 이메일·이름은 line, 비밀번호는 화면에 보이지 않는 password로만 읽는다. */
    private static void run(AdminCommand.Action action, List<String> lines, String... secrets) {
        var plain = new ArrayDeque<>(lines);
        var hidden = new ArrayDeque<>(Arrays.asList(secrets));
        command.execute(action, new AdminCommand.Prompt() {
            @Override
            public String line(String label) {
                return plain.pop();
            }

            @Override
            public char[] password(String label) {
                return hidden.pop().toCharArray();
            }
        });
        assertThat(plain).isEmpty();
        assertThat(hidden).isEmpty();
    }

    private static int admins() {
        return jdbc.sql("SELECT count(*) FROM users WHERE role = 'ADMIN'").query(Integer.class).single();
    }

    private static int users() {
        return jdbc.sql("SELECT count(*) FROM users").query(Integer.class).single();
    }

    private static String hashOf(String email) {
        return jdbc.sql("SELECT password_hash FROM users WHERE email = :email").param("email", email)
                .query(String.class).single();
    }

    @Test
    void bootstrapCreatesTheFirstAdmin() {
        run(AdminCommand.Action.BOOTSTRAP, List.of(" Root@Example.com ", " 운영자 "), PASSWORD, PASSWORD);

        assertThat(admins()).isEqualTo(1);
        assertThat(new BCryptPasswordEncoder().matches(PASSWORD, hashOf("root@example.com"))).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "a@example.com, 15, 15",
            "a@example.com, 73, 73",
            "a@example.com, 16, 17",
            "member1@example.com, 16, 16",
            "not-an-email, 16, 16"})
    void rejectedInputStoresNothing(String email, int first, int second) {
        int before = users();

        assertThatThrownBy(() -> run(AdminCommand.Action.BOOTSTRAP, List.of(email, "운영자"),
                "p".repeat(first), "p".repeat(second))).isInstanceOf(RuntimeException.class);

        assertThat(users()).isEqualTo(before);
        assertThat(admins()).isZero();
    }

    @Test
    void passwordLimitIsInBytes() {
        // 25자지만 UTF-8로 75바이트다.
        assertThatThrownBy(() -> run(AdminCommand.Action.BOOTSTRAP, List.of("a@example.com", "운영자"),
                "가".repeat(25), "가".repeat(25))).isInstanceOf(AdminCommand.Rejected.class);
        run(AdminCommand.Action.BOOTSTRAP, List.of("a@example.com", "운영자"), "가".repeat(24), "가".repeat(24));
        assertThat(admins()).isEqualTo(1);
    }

    @Test
    void secondBootstrapFailsButAddWorks() {
        run(AdminCommand.Action.BOOTSTRAP, List.of("a@example.com", "운영자"), PASSWORD, PASSWORD);

        assertThatThrownBy(() -> run(AdminCommand.Action.BOOTSTRAP, List.of("b@example.com", "둘째"),
                PASSWORD, PASSWORD)).isInstanceOf(AdminCommand.Rejected.class);
        assertThat(admins()).isEqualTo(1);

        run(AdminCommand.Action.ADD, List.of("b@example.com", "둘째"), PASSWORD, PASSWORD);
        assertThat(admins()).isEqualTo(2);
    }

    @Test
    void resetReplacesThePasswordAndDeletesSessions() {
        run(AdminCommand.Action.BOOTSTRAP, List.of("a@example.com", "운영자"), PASSWORD, PASSWORD);
        jdbc.sql("""
                INSERT INTO auth_sessions (id, user_id, created_at, expires_at)
                SELECT :id, id, now(), now() FROM users WHERE email = 'a@example.com'
                """).param("id", UUID.randomUUID()).update();

        run(AdminCommand.Action.RESET_PASSWORD, List.of("a@example.com"), "another-password-1", "another-password-1");

        assertThat(new BCryptPasswordEncoder().matches("another-password-1", hashOf("a@example.com"))).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM auth_sessions").query(Integer.class).single()).isZero();
        assertThatThrownBy(() -> run(AdminCommand.Action.RESET_PASSWORD, List.of("member1@example.com"),
                PASSWORD, PASSWORD)).isInstanceOf(AdminCommand.Rejected.class);
    }

    @Test
    void passwordsAsArgumentsAreRefused() {
        assertThat(AdminCommand.run(new String[] {"admin-bootstrap", "a@example.com", PASSWORD})).isEqualTo(2);
        assertThat(admins()).isZero();
    }

    @Test
    void concurrentBootstrapsCreateOneAdmin() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results = List.of("a@example.com", "b@example.com").stream()
                    .map(email -> executor.submit(() -> run(AdminCommand.Action.BOOTSTRAP, List.of(email, "운영자"),
                            PASSWORD, PASSWORD)))
                    .toList();
            int failures = 0;
            for (var result : results) {
                try {
                    result.get(30, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(AdminCommand.Rejected.class);
                    failures++;
                }
            }
            assertThat(failures).isEqualTo(1);
        }
        assertThat(admins()).isEqualTo(1);
    }
}
