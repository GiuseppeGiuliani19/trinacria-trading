package it.trinacria;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableAsync
@EnableScheduling
public class TrinacriaApplication {
    public static void main(String[] args) throws IOException {
        if (System.getenv("DB_URL") == null) protectData(Path.of("data"));
        SpringApplication.run(TrinacriaApplication.class, args);
    }

    /** Su Mac e Linux la cartella dei dati la apre solo chi avvia il programma. Su Windows lo fa già la cartella dell'utente. */
    private static void protectData(Path folder) throws IOException {
        Files.createDirectories(folder);
        if (Files.getFileStore(folder).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        }
    }

    /** Per i lavori periodici: separato da quello dei collegamenti in tempo reale, che hanno il loro. */
    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(6);
        scheduler.setThreadNamePrefix("lavori-");
        return scheduler;
    }
}
