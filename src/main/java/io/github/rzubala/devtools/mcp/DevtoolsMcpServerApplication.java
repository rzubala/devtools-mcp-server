package io.github.rzubala.devtools.mcp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DevtoolsMcpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(DevtoolsMcpServerApplication.class, args);
    }
}
