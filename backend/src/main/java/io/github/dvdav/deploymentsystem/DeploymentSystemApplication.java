package io.github.dvdav.deploymentsystem;

import java.util.Arrays;

import io.github.dvdav.deploymentsystem.security.CredentialKeyCommands;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class DeploymentSystemApplication {

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("keys")) {
            System.exit(runKeyCommand(Arrays.copyOfRange(args, 1, args.length)));
        }
        SpringApplication.run(DeploymentSystemApplication.class, args);
    }

    private static int runKeyCommand(String[] args) {
        try (var context = new SpringApplicationBuilder(DeploymentSystemApplication.class)
                .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF)
                .run("--logging.level.root=OFF")) {
            return context.getBean(CredentialKeyCommands.class).run(Arrays.asList(args));
        } catch (RuntimeException ignored) {
            System.err.println("The key command could not run. Check the database and encryption configuration.");
            return 1;
        }
    }
}
