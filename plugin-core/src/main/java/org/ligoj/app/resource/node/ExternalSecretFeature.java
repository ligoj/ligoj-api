/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import java.util.Objects;

import javax.cache.configuration.CompleteConfiguration;

import org.ligoj.bootstrap.resource.system.session.ISessionSettingsProvider;
import org.ligoj.bootstrap.resource.system.session.SessionSettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

/**
 * Tell the UI how long a change in OpenBao takes to apply: the time to live of the resolved secrets, in seconds,
 * <code>-1</code> when they never expire. It is the one of the {@link ExternalSecretResolver#CACHE} cache, so it
 * follows <code>cache.parameter-secrets.ttl</code>.
 */
@Component
public class ExternalSecretFeature implements ISessionSettingsProvider {

	/**
	 * Application data holding the time to live of the resolved secrets.
	 */
	static final String FEATURE = "external-secret-ttl";

	@Autowired
	private CacheManager cacheManager;

	@Override
	@SuppressWarnings("unchecked")
	public void decorate(final SessionSettings settings) {
		final var cache = (javax.cache.Cache<Object, Object>) Objects
				.requireNonNull(cacheManager.getCache(ExternalSecretResolver.CACHE)).getNativeCache();
		final CompleteConfiguration<Object, Object> configuration = cache.getConfiguration(CompleteConfiguration.class);
		final var ttl = configuration.getExpiryPolicyFactory().create().getExpiryForCreation();
		settings.getApplicationSettings().getData().put(FEATURE,
				String.valueOf(ttl.isEternal() ? -1 : ttl.getTimeUnit().toSeconds(ttl.getDurationAmount())));
	}
}
