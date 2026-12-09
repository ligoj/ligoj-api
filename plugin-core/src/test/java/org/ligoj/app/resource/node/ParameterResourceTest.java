/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.AbstractAppTest;
import org.ligoj.app.api.SubscriptionMode;
import org.ligoj.app.dao.ParameterRepository;
import org.ligoj.app.model.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * {@link ParameterResource} test cases.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
@Rollback
@Transactional
class ParameterResourceTest extends AbstractAppTest {

	@Autowired
	private ParameterResource resource;

	@Autowired
	private ParameterRepository repository;

	@BeforeEach
	void prepare() throws IOException {
		persistEntities("csv",
				new Class<?>[] { Node.class, Parameter.class, Project.class, Subscription.class, ParameterValue.class },
				StandardCharsets.UTF_8);
		persistSystemEntities();
	}

	@Test
	void getNotProvidedParameters() {
		repository.findOneExpected("service:bt:jira:pkey").setDefaultValue("DEFAULT_VALUE1");
		final var parameters = resource.getNotProvidedParameters("service:bt:jira:6", SubscriptionMode.LINK);
		Assertions.assertEquals(25, parameters.size());
		final var nonDummyStartIndex = 23;
		Assertions.assertEquals("service:bt:jira:pkey", parameters.get(nonDummyStartIndex).getId());
		Assertions.assertEquals("DEFAULT_VALUE1", parameters.get(nonDummyStartIndex).getDefaultValue());
		Assertions.assertFalse(parameters.get(nonDummyStartIndex).isSecured());
		Assertions.assertEquals("service:bt:jira:project", parameters.get(nonDummyStartIndex + 1).getId());
		Assertions.assertNull(parameters.get(nonDummyStartIndex + 1).getDefaultValue());
	}


	@Test
	void deprecatedFlagFromCsv() {
		// The optional `deprecated` CSV column reaches the entity and the view
		Assertions.assertEquals(Boolean.TRUE, repository.findOneExpected("service:bt:jira:jdbc-driver").getDeprecated());
		Assertions.assertNull(repository.findOneExpected("service:bt:jira:jdbc-url").getDeprecated());
		final var parameters = resource.getNotProvidedParameters("service:bt:jira", SubscriptionMode.LINK);
		Assertions.assertTrue(parameters.stream().filter(p -> "service:bt:jira:jdbc-driver".equals(p.getId())).findFirst().orElseThrow().isDeprecated());
		Assertions.assertFalse(parameters.stream().filter(p -> "service:bt:jira:jdbc-url".equals(p.getId())).findFirst().orElseThrow().isDeprecated());
	}

	@Test
	void getNotProvidedParametersTool() {
		final var parameters = resource.getNotProvidedParameters("service:bt:jira", SubscriptionMode.LINK);
		Assertions.assertEquals(32, parameters.size());
		Assertions.assertEquals("c_10", parameters.getFirst().getId());
		final var nonDummyStartIndex = 23;
		Assertions.assertEquals("service:bt:jira:jdbc-driver", parameters.get(nonDummyStartIndex).getId());
		Assertions.assertEquals("service:bt:jira:jdbc-password", parameters.get(nonDummyStartIndex + 1).getId());
		Assertions.assertTrue(parameters.get(nonDummyStartIndex + 1).isSecured());
		Assertions.assertEquals("service:bt:jira:jdbc-url", parameters.get(nonDummyStartIndex + 2).getId());
		Assertions.assertEquals("service:bt:jira:jdbc-user", parameters.get(nonDummyStartIndex + 3).getId());

		final var projectParameter = parameters.get(nonDummyStartIndex + 4);
		Assertions.assertEquals("service:bt:jira:password", projectParameter.getId());
		Assertions.assertTrue(projectParameter.isSecured());
		Assertions.assertEquals("service:bt:jira:pkey", parameters.get(nonDummyStartIndex + 5).getId());
		Assertions.assertFalse(parameters.get(nonDummyStartIndex + 5).isSecured());
		final var projectParameter2 = parameters.get(nonDummyStartIndex + 6);
		Assertions.assertEquals(ParameterType.INTEGER, projectParameter2.getType());
		Assertions.assertEquals("service:bt:jira", projectParameter2.getOwner().getId());
		Assertions.assertEquals("service:bt:jira:project", projectParameter2.getId());
		Assertions.assertEquals(1, projectParameter2.getMin().intValue());
		Assertions.assertNull(projectParameter2.getMax());
		Assertions.assertNull(projectParameter2.getValues());
	}

	@Test
	void getNotProvidedParametersServiceEmpty() {
		final var parameters = resource.getNotProvidedParameters("service:bt", SubscriptionMode.LINK);
		Assertions.assertEquals(0, parameters.size());
	}

	@Test
	void getNotProvidedParametersServiceToService() {
		final var parameters = resource.getNotProvidedParameters("service:id", SubscriptionMode.LINK);
		Assertions.assertEquals(2, parameters.size());
		Assertions.assertEquals("service:id:group", parameters.get(0).getId());
		Assertions.assertEquals("service:id:uid-pattern", parameters.get(1).getId());
	}

	@Test
	void getNotProvidedParametersServiceToTool() {
		final var parameters = resource.getNotProvidedParameters("service:id:ldap", SubscriptionMode.LINK);
		Assertions.assertEquals(19, parameters.size());
		final List<String> expected = Arrays.asList("service:id:ldap:base-dn", "service:id:ldap:companies-dn",
				"service:id:group", "service:id:ldap:groups-dn", "service:id:ldap:local-id-attribute",
				"service:id:ldap:locked-attribute", "service:id:ldap:locked-value", "service:id:ldap:password",
				"service:id:ldap:people-dn", "service:id:ldap:people-internal-dn", "service:id:ldap:people-class",
				"service:id:ldap:quarantine-dn", "service:id:ldap:referral", "service:id:ldap:uid-attribute",
				"service:id:uid-pattern", "service:id:ldap:url", "service:id:ldap:company-pattern",
				"service:id:ldap:department-attribute", "service:id:ldap:user-dn","service:id:ldap:login-attributes");
		Assertions.assertTrue(parameters.stream().map(ParameterVo::getId).allMatch(expected::contains));
	}

	@Test
	void getNotProvidedParametersServiceToToolCreate() {
		final var parameters = resource.getNotProvidedParameters("service:id:ldap", SubscriptionMode.CREATE);
		Assertions.assertEquals(21, parameters.size());
		final List<String> expected = Arrays.asList("service:id:ldap:base-dn", "service:id:ldap:companies-dn",
				"service:id:group", "service:id:ldap:groups-dn", "service:id:ldap:local-id-attribute",
				"service:id:ldap:locked-attribute", "service:id:ldap:locked-value", "service:id:ou",
				"service:id:parent-group", "service:id:ldap:password", "service:id:ldap:people-dn",
				"service:id:ldap:people-internal-dn", "service:id:ldap:people-class", "service:id:ldap:quarantine-dn",
				"service:id:ldap:referral", "service:id:ldap:uid-attribute", "service:id:uid-pattern",
				"service:id:ldap:url", "service:id:ldap:department-attribute", "service:id:ldap:company-pattern",
				"service:id:ldap:user-dn",
				"service:id:ldap:login-attributes"
				);
		Assertions.assertTrue(parameters.stream().map(ParameterVo::getId).allMatch(expected::contains));
	}

	@Test
	void findByIdInternalNotExists() {
		Assertions.assertThrows(EntityNotFoundException.class, () -> resource.findByIdInternal("not-exists"));
	}

	@Test
	void findByIdInternalNotVisible() {
		initSpringSecurityContext("any");
		Assertions.assertThrows(EntityNotFoundException.class,
				() -> resource.findByIdInternal("service:id:ldap:base-dn"));
	}

	@Test
	void findByIdInternal() {
		Assertions.assertEquals("service:id:ldap:base-dn",
				resource.findByIdInternal("service:id:ldap:base-dn").getId());
	}

	@Test
	void getNotProvidedParametersServiceToNode() {
		final var parameters = resource.getNotProvidedParameters("service:id:ldap:dig", SubscriptionMode.LINK);
		Assertions.assertEquals(1, parameters.size());
		Assertions.assertEquals("service:id:group", parameters.getFirst().getId());
	}

	@Test
	void getNotProvidedParametersAllMode() {
		// A parameter of the LINK mode only, along the ones of the CREATE mode only
		final var linkOnly = new Parameter();
		linkOnly.setId("service:id:link-only");
		linkOnly.setOwner(em.find(Node.class, "service:id"));
		linkOnly.setMode(SubscriptionMode.LINK);
		em.persist(linkOnly);

		// A node in ALL mode serves both modes: it accepts the parameters of every mode
		final var parameters = resource.getNotProvidedParameters("service:id:ldap:dig", SubscriptionMode.ALL);
		Assertions.assertEquals(List.of("service:id:group", "service:id:link-only", "service:id:ou", "service:id:parent-group"),
				parameters.stream().map(ParameterVo::getId).toList());
		// The mode of each parameter is exposed
		Assertions.assertEquals(List.of(SubscriptionMode.ALL, SubscriptionMode.LINK, SubscriptionMode.CREATE, SubscriptionMode.CREATE),
				parameters.stream().map(ParameterVo::getMode).toList());

		// A subscription gets the parameters of its own mode only
		Assertions.assertEquals(List.of("service:id:group", "service:id:link-only"),
				resource.getNotProvidedParameters("service:id:ldap:dig", SubscriptionMode.LINK).stream().map(ParameterVo::getId).toList());
		Assertions.assertEquals(List.of("service:id:group", "service:id:ou", "service:id:parent-group"),
				resource.getNotProvidedParameters("service:id:ldap:dig", SubscriptionMode.CREATE).stream().map(ParameterVo::getId).toList());
	}

	@Test
	void getNotProvidedAndAssociatedParametersAllMode() {
		// The edition of a node in ALL mode lists the parameters of every mode, valued or not
		final var parameters = resource.getNotProvidedAndAssociatedParameters("service:id:ldap:dig", SubscriptionMode.ALL)
				.stream().map(ParameterVo::getId).toList();
		Assertions.assertTrue(parameters.contains("service:id:ldap:url"));
		Assertions.assertTrue(parameters.contains("service:id:ou"));
		Assertions.assertTrue(parameters.contains("service:id:parent-group"));
	}

	@Autowired
	private ExternalSecretResolver resolver;

	@Test
	void externalPrefix() {
		ExternalSecretResolverTest.mockStore(resolver);
		try {
			final var parameters = resource.getNotProvidedAndAssociatedParameters("service:bt:jira:6", SubscriptionMode.LINK);
			final var password = parameters.stream().filter(p -> "service:bt:jira:password".equals(p.getId())).findFirst().orElseThrow();
			Assertions.assertEquals("secret/data/ligoj/service:bt:jira:password", password.getExternalPrefix());
			Assertions.assertTrue(password.getAvailableForExternal());
			repository.findOneExpected("service:bt:jira:url").setAvailableForExternal(false);
			final var url = resource.getNotProvidedAndAssociatedParameters("service:bt:jira:6", SubscriptionMode.LINK).stream()
					.filter(p -> "service:bt:jira:url".equals(p.getId())).findFirst().orElseThrow();
			Assertions.assertFalse(url.getAvailableForExternal());
			Assertions.assertNull(url.getExternalPrefix());
			Assertions.assertNull(parameters.stream().filter(p -> "service:bt:jira:project".equals(p.getId())).findFirst()
					.orElseThrow().getExternalPrefix());
			Assertions.assertEquals("secret/data/ligoj/service:bt:jira:password",
					resource.getNotProvidedParameters("service:bt:jira", SubscriptionMode.LINK).stream()
							.filter(p -> "service:bt:jira:password".equals(p.getId())).findFirst().orElseThrow()
							.getExternalPrefix());
		} finally {
			ExternalSecretResolverTest.restoreStore(resolver);
		}
		// Disabled store
		Assertions.assertTrue(resource.getNotProvidedAndAssociatedParameters("service:bt:jira:6", SubscriptionMode.LINK).stream()
				.allMatch(p -> p.getExternalPrefix() == null));
	}
}
