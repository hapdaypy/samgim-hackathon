package com.samgim.admin;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

import com.samgim.common.Texts;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 운영자가 서버에서 실행하는 관리자 계정 명령. 웹 서버를 띄우지 않고 DB에만 접속한다. */
public final class AdminCommand {
    private static final int MIN_PASSWORD = 16;
    private static final int MAX_PASSWORD_BYTES = 72;
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+");

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();

    AdminCommand(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public static boolean handles(String[] args) {
        return args.length > 0 && Action.from(args[0]) != null;
    }

    /** 끝 코드를 돌려준다. */
    public static int run(String[] args) {
        if (args.length != 1) {
            System.err.println("명령 이름만 적어 주세요. 이메일과 비밀번호는 실행한 뒤에 입력합니다.");
            return 2;
        }
        var console = System.console();
        if (console == null) {
            System.err.println("비밀번호가 화면에 보이지 않게 터미널에서 직접 실행해 주세요.");
            return 2;
        }
        try (var context = new SpringApplicationBuilder(Database.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .run()) {
            var command = new AdminCommand(context.getBean(JdbcClient.class),
                    context.getBean(PlatformTransactionManager.class));
            command.execute(Action.from(args[0]), new Prompt() {
                @Override
                public String line(String label) {
                    return console.readLine("%s: ", label);
                }

                @Override
                public char[] password(String label) {
                    return console.readPassword("%s: ", label);
                }
            });
            console.printf("완료했습니다.%n");
            return 0;
        } catch (Rejected rejected) {
            System.err.println(rejected.getMessage());
            return 1;
        }
    }

    void execute(Action action, Prompt prompt) {
        String email = required(prompt.line("이메일")).strip().toLowerCase(Locale.ROOT);
        if (email.length() > 255 || Texts.hasNul(email) || !EMAIL.matcher(email).matches()) {
            throw new Rejected("이메일 형식이 아닙니다.");
        }
        String name = null;
        if (action != Action.RESET_PASSWORD) {
            name = required(prompt.line("이름")).strip();
            if (name.isEmpty() || Texts.length(name) > 50 || Texts.hasNul(name)) {
                throw new Rejected("이름은 1자 이상 50자 이하여야 합니다.");
            }
        }
        String hash = passwords.encode(readPassword(prompt));
        if (action == Action.RESET_PASSWORD) {
            replacePassword(email, hash);
        } else {
            create(action == Action.BOOTSTRAP, email, name, hash);
        }
    }

    private String readPassword(Prompt prompt) {
        char[] first = prompt.password("비밀번호(16자 이상)");
        char[] second = prompt.password("비밀번호 확인");
        if (first == null || second == null || !Arrays.equals(first, second)) {
            throw new Rejected("두 비밀번호가 다릅니다.");
        }
        String password = new String(first);
        Arrays.fill(first, '\0');
        Arrays.fill(second, '\0');
        if (Texts.length(password) < MIN_PASSWORD
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new Rejected("비밀번호는 16자 이상, UTF-8 72바이트 이하여야 합니다.");
        }
        return password;
    }

    private void create(boolean first, String email, String name, String hash) {
        transaction.executeWithoutResult(status -> {
            // 동시에 실행해도 첫 관리자가 하나만 생기게 확인과 저장을 한 줄로 세운다.
            jdbc.sql("SELECT pg_advisory_xact_lock(7264002)").query((row, number) -> number).single();
            if (first && jdbc.sql("SELECT EXISTS (SELECT 1 FROM users WHERE role = 'ADMIN')")
                    .query(Boolean.class).single()) {
                throw new Rejected("관리자가 이미 있습니다. 추가하려면 admin-add를 쓰세요.");
            }
            int inserted = jdbc.sql("""
                    INSERT INTO users (email, password_hash, name, role, created_at)
                    VALUES (:email, :hash, :name, 'ADMIN', :now)
                    ON CONFLICT (email) DO NOTHING
                    """)
                    .param("email", email)
                    .param("hash", hash)
                    .param("name", name)
                    .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                    .update();
            if (inserted == 0) {
                throw new Rejected("이미 있는 이메일입니다. 기존 계정은 관리자로 바꾸지 않습니다.");
            }
        });
    }

    private void replacePassword(String email, String hash) {
        transaction.executeWithoutResult(status -> {
            long id = jdbc.sql("SELECT id FROM users WHERE email = :email AND role = 'ADMIN' FOR UPDATE")
                    .param("email", email)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new Rejected("그 이메일의 관리자가 없습니다."));
            jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id")
                    .param("hash", hash)
                    .param("id", id)
                    .update();
            jdbc.sql("DELETE FROM auth_sessions WHERE user_id = :id").param("id", id).update();
        });
    }

    private static String required(String value) {
        if (value == null) {
            throw new Rejected("입력이 끝났습니다.");
        }
        return value;
    }

    enum Action {
        BOOTSTRAP("admin-bootstrap"), ADD("admin-add"), RESET_PASSWORD("admin-reset-password");

        private final String command;

        Action(String command) {
            this.command = command;
        }

        static Action from(String command) {
            return Arrays.stream(values()).filter(action -> action.command.equals(command)).findFirst().orElse(null);
        }
    }

    interface Prompt {
        String line(String label);

        char[] password(String label);
    }

    static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message);
        }
    }

    // @Configuration을 붙이지 않아 서버의 컴포넌트 검색에는 잡히지 않는다.
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class, FlywayAutoConfiguration.class})
    static class Database {}
}
