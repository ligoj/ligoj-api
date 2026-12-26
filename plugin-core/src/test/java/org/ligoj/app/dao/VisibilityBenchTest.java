/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.dao;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.iam.dao.CacheCompanyRepository;
import org.ligoj.app.iam.dao.CacheGroupRepository;
import org.ligoj.bootstrap.AbstractSecurityTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntSupplier;

/**
 * PostgreSQL visibility bench: times the security filtered repository queries for a non administrator user receiving
 * many delegations, and checks their row counts. Skipped unless the system property <code>ligoj.bench.jdbc</code>
 * names a PostgreSQL database whose URL contains "bench". An empty database is created and loaded with the fictional
 * data of <code>src/test/bench/visibility/seed.sql</code>. See <code>src/test/bench/visibility/README.md</code>.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/bench/visibility-context.xml")
@EnabledIfSystemProperty(named = "ligoj.bench.jdbc", matches = "jdbc:postgresql:.*bench.*",
		disabledReason = "PostgreSQL visibility bench: -Dligoj.bench.jdbc=jdbc:postgresql://<host>/<database containing 'bench'>")
class VisibilityBenchTest extends AbstractSecurityTest {

	private static final String USER = "bench";

	private static final int RUNS = Integer.getInteger("ligoj.bench.runs", 5);

	private static final Path BASEDIR = Path.of(System.getProperty("basedir", "."));

	@Autowired
	private DataSource dataSource;

	@Autowired
	private CacheGroupRepository groupRepository;

	@Autowired
	private CacheCompanyRepository companyRepository;

	@Autowired
	private ProjectRepository projectRepository;

	@Autowired
	private SubscriptionRepository subscriptionRepository;

	/**
	 * A timed repository call returning its number of rows.
	 */
	private record Scenario(String name, int expected, IntSupplier rows) {
	}

	/**
	 * Load the fictional data into an empty database. A database holding other data is refused.
	 */
	private void seed() throws SQLException {
		final var jdbc = new JdbcTemplate(dataSource);
		if (jdbc.queryForObject("SELECT COUNT(*) FROM ligoj_cache_user WHERE id = ?", Integer.class, USER) > 0) {
			return;
		}
		Assertions.assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ligoj_project", Integer.class)
				+ jdbc.queryForObject("SELECT COUNT(*) FROM ligoj_cache_user", Integer.class),
				"Not a bench database: no user 'bench' and not empty, the seed is not loaded");
		try (var connection = dataSource.getConnection()) {
			ScriptUtils.executeSqlScript(connection,
					new FileSystemResource(BASEDIR.resolve("src/test/bench/visibility/seed.sql")));
		}
	}

	@Test
	void bench() throws SQLException, IOException {
		seed();
		initSpringSecurityContext(USER);
		final var subscriptions = new JdbcTemplate(dataSource).queryForList(
				"SELECT s.id FROM ligoj_subscription s INNER JOIN ligoj_project p ON p.id = s.project WHERE p.pkey = ?",
				Integer.class, "prj-0012");
		final var page = PageRequest.of(0, 10, Sort.by("id"));
		final var scenarios = List.of(
				new Scenario("Visible groups `CacheGroupRepository.findAll(user)`", 650,
						() -> groupRepository.findAll(USER).size()),
				new Scenario("Writable groups `findAllWrite(user)`", 254, () -> groupRepository.findAllWrite(USER).size()),
				new Scenario("Administered groups `findAllAdmin(user)`", 97, () -> groupRepository.findAllAdmin(USER).size()),
				new Scenario("Groups page and count `findAll(user, criteria, page)`", 650,
						() -> (int) groupRepository.findAll(USER, "", page).getTotalElements()),
				new Scenario("Visible companies `CacheCompanyRepository.findAll(user)`", 7,
						() -> companyRepository.findAll(USER).size()),
				new Scenario("Writable companies `findAllWrite(user)`", 5, () -> companyRepository.findAllWrite(USER).size()),
				new Scenario("Administered companies `findAllAdmin(user)`", 3,
						() -> companyRepository.findAllAdmin(USER).size()),
				new Scenario("Projects page and count `ProjectRepository.findAllLight`", 279,
						() -> (int) projectRepository.findAllLight(USER, "", PageRequest.of(0, 10, Sort.by("name")))
								.getTotalElements()),
				new Scenario("Subscriptions `SubscriptionRepository.findAllVisibleLight`", 837,
						() -> subscriptionRepository.findAllVisibleLight(USER).size()),
				new Scenario("Visible group `CacheGroupRepository.findById(user, id)`", 1,
						() -> groupRepository.findById(USER, "prj-0012") == null ? 0 : 1),
				new Scenario("Hidden group `CacheGroupRepository.findById(user, id)`", 0,
						() -> groupRepository.findById(USER, "prj-0001") == null ? 0 : 1),
				new Scenario("Company `CacheCompanyRepository.findById(user, id)`", 1,
						() -> companyRepository.findById(USER, "int-01") == null ? 0 : 1),
				new Scenario("Subscriptions `findAllVisible(ids, user)` with 3 ids", 3,
						() -> subscriptionRepository.findAllVisible(subscriptions, USER).size()));

		final var report = new StringBuilder("| Query | Rows | Median ms | Min ms |\n|---|---|---|---|\n");
		for (final var scenario : scenarios) {
			// Warm up, then time
			Assertions.assertEquals(scenario.expected(), scenario.rows().getAsInt(), scenario.name());
			final var times = new long[RUNS];
			for (var i = 0; i < RUNS; i++) {
				final var start = System.nanoTime();
				final var rows = scenario.rows().getAsInt();
				times[i] = System.nanoTime() - start;
				Assertions.assertEquals(scenario.expected(), rows, scenario.name());
			}
			Arrays.sort(times);
			report.append(String.format(Locale.ROOT, "| %s | %d | %.1f | %.1f |%n", scenario.name(), scenario.expected(),
					times[RUNS / 2] / 1e6, times[0] / 1e6));
		}
		final var file = BASEDIR.resolve("target/bench-visibility.md");
		Files.writeString(file, report);
		log.info("Visibility bench, median of {} runs, written to {}\n{}", RUNS, file, report);
	}
}
