package com.autotrade;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AutoTradeBackendApplication {

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(AutoTradeBackendApplication.class, args);
        // GitHub Actions 執行單一工作（APP_RUNNER_JOB）時，做完就結束，exit code 代表成功或失敗
        String job = context.getEnvironment().getProperty("app.runner.job");
        String analyst = context.getEnvironment().getProperty("app.analyst.command");
        if ((job != null && !job.isBlank()) || (analyst != null && !analyst.isBlank())) {
            System.exit(SpringApplication.exit(context));
        }
    }
}
