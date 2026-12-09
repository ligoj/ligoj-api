/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import jakarta.transaction.Transactional;
import org.jasypt.exceptions.EncryptionInitializationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.AbstractAppTest;
import org.ligoj.app.dao.ParameterRepository;
import org.ligoj.app.model.Node;
import org.ligoj.app.model.Parameter;
import org.ligoj.app.model.ParameterValue;
import org.ligoj.app.model.Project;
import org.ligoj.app.model.Subscription;
import org.ligoj.bootstrap.core.crypto.VaultPasswordStore;
import org.ligoj.bootstrap.core.resource.BusinessException;
import org.ligoj.bootstrap.resource.system.configuration.ConfigurationResource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.AopTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

/**
 * {@link ExternalSecretResolver} test cases.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
@Rollback
@Transactional
class ExternalSecretResolverTest extends AbstractAppTest {

	private static final String PASSWORD = "service:bt:jira:password";
	private static final String JIRA = "secret/data/ligoj/" + PASSWORD;

	@Autowired
	private ExternalSecretResolver resolver;

	@Autowired
	private ParameterRepository parameterRepository;

	@Autowired
	private ConfigurationResource configurationResource;

	private VaultPasswordStore store;

	/**
	 * Install a mocked store in the given resolver, enabled.
	 *
	 * @param resolver The resolver, possibly a proxy.
	 * @return The mocked store.
	 */
	static VaultPasswordStore mockStore(final ExternalSecretResolver resolver) {
		final var store = Mockito.mock(VaultPasswordStore.class);
		Mockito.doReturn(true).when(store).isEnabled();
		AopTestUtils.<ExternalSecretResolver>getUltimateTargetObject(resolver).store = store;
		return store;
	}

	/**
	 * Restore the default store of the given resolver.
	 *
	 * @param resolver The resolver, possibly a proxy.
	 */
	static void restoreStore(final ExternalSecretResolver resolver) {
		AopTestUtils.<ExternalSecretResolver>getUltimateTargetObject(resolver).store = new VaultPasswordStore();
	}

	@BeforeEach
	void prepare() throws IOException {
		persistEntities("csv",
				new Class<?>[]{Node.class, Parameter.class, Project.class, Subscription.class, ParameterValue.class},
				StandardCharsets.UTF_8);
		persistSystemEntities();
		clearAllCache();
		store = mockStore(resolver);
	}

	@AfterEach
	void restore() {
		restoreStore(resolver);
		clearAllCache();
	}

	private void setPattern(final String pattern) {
		configurationResource.put(ExternalSecretResolver.PATTERN, pattern);
	}

	private boolean isSecretCacheEmpty() {
		return !((javax.cache.Cache<?, ?>) cacheManager.getCache(ExternalSecretResolver.CACHE).getNativeCache()).iterator()
				.hasNext();
	}

	// Pattern

	@Test
	void getPatternDefault() {
		Assertions.assertEquals("secret/data/ligoj/${parameter}", resolver.getPattern(ExternalSecretResolver.PATTERN));
	}

	@Test
	void getPatternSystemProperty() {
		System.setProperty(ExternalSecretResolver.PATTERN, " secret/data/x/${parameter} ");
		try {
			Assertions.assertEquals("secret/data/x/${parameter}", resolver.getPattern(ExternalSecretResolver.PATTERN));
		} finally {
			System.clearProperty(ExternalSecretResolver.PATTERN);
		}
	}

	@Test
	void getPatternDatabase() {
		setPattern("secret/data/db/${service}");
		Assertions.assertEquals("secret/data/db/${service}", resolver.getPattern(ExternalSecretResolver.PATTERN));
	}

	// Prefix

	@Test
	void getPrefix() {
		final var parameter = parameterRepository.findOneExpected(PASSWORD);
		Assertions.assertEquals(JIRA, resolver.getPrefix("service:bt:jira:6", parameter));
		// The default scope does not depend on the node
		Assertions.assertEquals(JIRA, resolver.getPrefix("service:bt", parameter));
		setPattern("/v1/secret/data/ligoj/${service}/${parameter}/");
		Assertions.assertEquals("secret/data/ligoj/service:bt/service:bt:jira:password",
				resolver.getPrefix("service:bt:jira:6", parameter));
	}

	@Test
	void getPrefixNode() {
		setPattern("secret/data/ligoj/${parameter}/${node}");
		Assertions.assertEquals("secret/data/ligoj/service:bt:jira:password/service:bt:jira:6",
				resolver.getPrefix("service:bt:jira:6", parameterRepository.findOneExpected(PASSWORD)));
	}

	@Test
	void getPrefixNotPossible() {
		final var parameter = parameterRepository.findOneExpected(PASSWORD);
		Assertions.assertNull(resolver.getPrefix("service:bt:jira:6", parameterRepository.findOneExpected("service:bt:jira:project")));
		parameter.setAvailableForExternal(false);
		Assertions.assertNull(resolver.getPrefix("service:bt:jira:6", parameter));
		parameter.setAvailableForExternal(true);
		Assertions.assertEquals(JIRA, resolver.getPrefix("service:bt:jira:6", parameter));
		setPattern("secret/${unknown}");
		Assertions.assertNull(resolver.getPrefix("service:bt:jira:6", parameter));
		setPattern("secret/data/ligoj/${plugin}");
		Mockito.doReturn(false).when(store).isEnabled();
		Assertions.assertFalse(resolver.isEnabled());
		Assertions.assertNull(resolver.getPrefix("service:bt:jira:6", parameter));
	}

	// Check

	@Test
	void checkValid() {
		Assertions.assertEquals(new ExternalReference(JIRA, "password"), resolver.check(JIRA, "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals(new ExternalReference(JIRA + "/prod", "pwd"),
				resolver.check(" " + JIRA + "/prod#pwd ", "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals(new ExternalReference(JIRA, "password"),
				resolver.check("/v1/" + JIRA, "service:bt:jira:6", PASSWORD));
	}

	@Test
	void checkRefusesEscapes() {
		Stream.of(JIRA + "2", JIRA + "/../../master", JIRA + "/./x", JIRA + "//x", JIRA + "/", JIRA + "/x?y",
						JIRA + "/%2e%2e", JIRA + "/a b", JIRA + "/a\tb", JIRA + "/a\\b", JIRA + "/a\u0001b", JIRA + "#",
						JIRA + "#a/b", JIRA + "#a b", " ", "", null, "secret/data/ligoj/service:build:jenkins")
				.forEach(reference -> Assertions.assertNull(resolver.check(reference, "service:bt:jira:6", PASSWORD),
						String.valueOf(reference)));
	}

	@Test
	void checkDefaultRefusesOtherParameter() {
		// A subscription value cannot reference the secret of another parameter, such as the admin password
		Assertions.assertNull(resolver.check("secret/data/ligoj/" + PASSWORD, "service:bt:jira:6", "service:bt:jira:pkey"));
		Assertions.assertNull(resolver.check("secret/data/ligoj/service:bt:jira#password", "service:bt:jira:6",
				"service:bt:jira:pkey"));
		Assertions.assertEquals(new ExternalReference("secret/data/ligoj/service:bt:jira:pkey", "pkey"),
				resolver.check("secret/data/ligoj/service:bt:jira:pkey", "service:bt:jira:6", "service:bt:jira:pkey"));
	}

	@Test
	void checkRefusesMaster() {
		setPattern("secret/data/ligoj");
		Mockito.doReturn("secret/data/ligoj/master").when(store).getPath();
		Assertions.assertNull(resolver.check("secret/data/ligoj/master", "service:bt:jira:6", PASSWORD));
		Assertions.assertNull(resolver.check("secret/data/ligoj/master#password", "service:bt:jira:6", PASSWORD));
		Assertions.assertNotNull(resolver.check("secret/data/ligoj/other", "service:bt:jira:6", PASSWORD));
	}

	@Test
	void checkUnknownVariable() {
		setPattern("secret/${unknown}");
		Assertions.assertNull(resolver.check("secret/x", "service:bt:jira:6", PASSWORD));
	}

	// Resolution

	@Test
	void resolve() {
		Mockito.doReturn(" v ").when(store).read(JIRA, "password");
		Assertions.assertEquals("v", resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals("v", resolver.resolve(JIRA + "#password", "service:bt:jira:4", PASSWORD));
		Mockito.verify(store, Mockito.times(1)).read(JIRA, "password");
	}

	@Test
	void resolveCachedOtherScope() {
		Mockito.doReturn("v").when(store).read(JIRA, "password");
		Assertions.assertEquals("v", resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals("external-scope", Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA, "service:bt:jira:6", "service:bt:jira:user")).getMessage());
		setPattern("secret/data/ligoj/${parameter}/${node}");
		Assertions.assertEquals("external-scope", Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA + "/service:bt:jira:6", "service:bt:jira:4", PASSWORD)).getMessage());
		Mockito.verify(store, Mockito.times(1)).read(JIRA, "password");
	}

	@Test
	void resolveFailure() {
		final var cause = "Unable to read the secret from http://localhost/v1/" + JIRA + ": HTTP 404";
		Mockito.doThrow(new EncryptionInitializationException(cause)).when(store).read(JIRA, "password");
		final var e = Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals("external-read", e.getMessage());
		Assertions.assertArrayEquals(new Object[]{PASSWORD, cause}, e.getParameters());
		Assertions.assertThrows(BusinessException.class, () -> resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD));
		Mockito.verify(store, Mockito.times(2)).read(JIRA, "password");
		Assertions.assertTrue(isSecretCacheEmpty());
	}

	@Test
	void resolveBlank() {
		Mockito.doReturn("  ").when(store).read(JIRA, "password");
		Assertions.assertEquals("external-read", Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD)).getMessage());
		Assertions.assertTrue(isSecretCacheEmpty());
	}

	@Test
	void resolveOutOfScope() {
		final var e = Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA + "/../x", "service:bt:jira:6", PASSWORD));
		Assertions.assertEquals("external-scope", e.getMessage());
		Assertions.assertArrayEquals(new Object[]{PASSWORD}, e.getParameters());
		Mockito.verify(store, Mockito.never()).read(Mockito.any(), Mockito.any());
	}

	@Test
	void resolveDisabled() {
		Mockito.doReturn(false).when(store).isEnabled();
		Assertions.assertEquals("external-not-configured", Assertions.assertThrows(BusinessException.class,
				() -> resolver.resolve(JIRA, "service:bt:jira:6", PASSWORD)).getMessage());
		Mockito.verify(store, Mockito.never()).read(Mockito.any(), Mockito.any());
	}
}
