package fi.sanapeli;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@SpringBootApplication
public class WordGameApplication {
    public static void main(String[] args) {
        SpringApplication.run(WordGameApplication.class, args);
    }

    @Bean
    Clock gameClock() {
        return Clock.systemUTC();
    }
}
