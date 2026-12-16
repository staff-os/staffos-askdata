
package io.staffos.askdata;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class AskdataApplication {
	public static void main(String[] args) {
		SpringApplication.run(AskdataApplication.class, args);
	}
}
