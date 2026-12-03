package com.hypeman;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Scheduling runs the daily storage cleanup (MediaCleanup). */
@SpringBootApplication
@EnableScheduling
public class HypemanApplication {

    public static void main(String[] args) {
        SpringApplication.run(HypemanApplication.class, args);
    }

}
