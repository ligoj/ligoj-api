/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import java.util.HashMap;
import java.util.concurrent.TimeUnit;

import javax.cache.configuration.CompleteConfiguration;
import javax.cache.configuration.MutableConfiguration;
import javax.cache.expiry.Duration;
import javax.cache.expiry.ModifiedExpiryPolicy;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.AbstractAppTest;
import org.ligoj.bootstrap.resource.system.session.ApplicationSettings;
import org.ligoj.bootstrap.resource.system.session.SessionSettings;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Test class of {@link ExternalSecretFeature}: the UI tells how long a change in OpenBao takes to apply.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
class ExternalSecretFeatureTest extends AbstractAppTest {

	@Autowired
	private ExternalSecretFeature feature;

	private static SessionSettings newSettings() {
		final var settings = new SessionSettings();
		settings.setUserSettings(new HashMap<>());
		// Injected by Spring in a session: no setter
		ReflectionTestUtils.setField(settings, "applicationSettings", new ApplicationSettings());
		return settings;
	}

	@Test
	void decorate() {
		final var settings = newSettings();
		feature.decorate(settings);
		// The default time to live of the resolved secrets, 5 minutes
		Assertions.assertEquals("300", settings.getApplicationSettings().getData().get("external-secret-ttl"));
	}

	@Test
	void decorateEternal() {
		final var configuration = new MutableConfiguration<>()
				.setExpiryPolicyFactory(ModifiedExpiryPolicy.factoryOf(Duration.ETERNAL));
		final var settings = newSettings();
		newFeature(configuration).decorate(settings);
		Assertions.assertEquals("-1", settings.getApplicationSettings().getData().get("external-secret-ttl"));
	}

	@Test
	void decorateMinutes() {
		final var configuration = new MutableConfiguration<>()
				.setExpiryPolicyFactory(ModifiedExpiryPolicy.factoryOf(new Duration(TimeUnit.MINUTES, 2)));
		final var settings = newSettings();
		newFeature(configuration).decorate(settings);
		Assertions.assertEquals("120", settings.getApplicationSettings().getData().get("external-secret-ttl"));
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static ExternalSecretFeature newFeature(final CompleteConfiguration configuration) {
		final var cache = Mockito.mock(javax.cache.Cache.class);
		Mockito.when(cache.getConfiguration(CompleteConfiguration.class)).thenReturn(configuration);
		final var springCache = Mockito.mock(Cache.class);
		Mockito.when(springCache.getNativeCache()).thenReturn(cache);
		final var cacheManager = Mockito.mock(CacheManager.class);
		Mockito.when(cacheManager.getCache(ExternalSecretResolver.CACHE)).thenReturn(springCache);
		final var feature = new ExternalSecretFeature();
		ReflectionTestUtils.setField(feature, "cacheManager", cacheManager);
		return feature;
	}
}
