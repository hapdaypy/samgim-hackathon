package com.samgim;

import com.samgim.admin.AdminCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SamgimApplication {
    public static void main(String[] args) {
        if (AdminCommand.handles(args)) {
            System.exit(AdminCommand.run(args));
        }
        SpringApplication.run(SamgimApplication.class, args);
    }
}
