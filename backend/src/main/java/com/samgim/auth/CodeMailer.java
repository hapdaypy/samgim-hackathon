package com.samgim.auth;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** 인증번호 메일을 응답과 따로 보낸다. 로그에는 주소와 번호를 남기지 않는다. */
@Component
class CodeMailer {
    private static final Logger log = LoggerFactory.getLogger(CodeMailer.class);

    private final ObjectProvider<JavaMailSender> sender;
    private final String host;
    private final String from;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1000));

    CodeMailer(ObjectProvider<JavaMailSender> sender, @Value("${spring.mail.host:}") String host,
               @Value("${app.mail-from}") String from) {
        this.sender = sender;
        this.host = host;
        this.from = from;
        executor.allowCoreThreadTimeOut(true);
    }

    void send(String email, String code) {
        var mail = sender.getIfAvailable();
        if (host.isBlank() || mail == null) {
            log.warn("MAIL_HOST가 없어 인증번호 메일을 보내지 않았습니다.");
            return;
        }
        var message = new SimpleMailMessage();
        if (!from.isBlank()) {
            message.setFrom(from);
        }
        message.setTo(email);
        message.setSubject("[삼김] 인증번호");
        message.setText("인증번호: " + code + "\n5분 안에 입력해 주세요.");
        try {
            executor.execute(() -> {
                try {
                    mail.send(message);
                } catch (RuntimeException exception) {
                    // 예외 문구에 주소나 본문이 들어갈 수 있어 종류만 남긴다.
                    log.warn("인증번호 메일을 보내지 못했습니다: {}", exception.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException exception) {
            log.warn("인증번호 메일 대기열이 가득 찼습니다.");
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
