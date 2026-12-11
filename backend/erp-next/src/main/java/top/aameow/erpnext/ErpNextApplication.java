package top.aameow.erpnext;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ErpNextApplication {
    public static void main(String[] args) {
        SpringApplication.run(ErpNextApplication.class, args);
    }
}