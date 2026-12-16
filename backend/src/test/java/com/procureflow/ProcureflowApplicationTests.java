package com.procureflow;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Seeding is forced off so that a leftover environment variable cannot write to the main database.
@SpringBootTest(properties = "procureflow.seed.enabled=false")
class ProcureflowApplicationTests {

	@Test
	void contextLoads() {
	}

}
