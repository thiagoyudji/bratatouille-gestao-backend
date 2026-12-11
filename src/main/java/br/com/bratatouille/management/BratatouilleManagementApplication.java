package br.com.bratatouille.management;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class BratatouilleManagementApplication {

	public static void main(String[] args) {
		SpringApplication.run(BratatouilleManagementApplication.class, args);
	}

}
