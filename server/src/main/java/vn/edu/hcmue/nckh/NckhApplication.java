package vn.edu.hcmue.nckh;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class NckhApplication {
    public static void main(String[] args) {
        SpringApplication.run(NckhApplication.class, args);
    }
}
