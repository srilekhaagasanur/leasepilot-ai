package com.leasepilot.backend;

import org.junit.jupiter.api.Test;

// The simplest check: the whole app starts against the test database
// (all beans wire up, Flyway migrations run, and Hibernate agrees with the tables).
class BackendApplicationTests extends IntegrationTest {

	@Test
	void contextLoads() {
	}

}
