package com.procureflow;

import com.procureflow.config.ProductionSettingsCheck;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ProcureflowApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(ProcureflowApplication.class);
		application.addListeners(new ProductionSettingsCheck());
		application.run(args);
	}

}
