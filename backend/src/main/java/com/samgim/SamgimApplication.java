package com.samgim;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SamgimApplication {
    public static void main(String[] args) {
        SpringApplication.run(SamgimApplication.class, args);
    }
}
