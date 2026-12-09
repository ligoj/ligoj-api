/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.jasypt.exceptions.EncryptionInitializationException;
import org.ligoj.app.model.Parameter;
import org.ligoj.app.model.ParameterType;
import org.ligoj.bootstrap.core.crypto.CryptoHelper;
import org.ligoj.bootstrap.core.crypto.VaultPasswordStore;
import org.ligoj.bootstrap.dao.system.SystemConfigurationRepository;
import org.ligoj.bootstrap.model.system.SystemConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.stereotype.Component;

import javax.cache.annotation.CacheKey;
import javax.cache.annotation.CacheResult;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolve the parameter values referencing an external secret, read through the connection of the master password.
 * A reference is <code>path</code> or <code>path#field</code>, the default field being the last segment of the
 * parameter identifier. The path must be in the scope given by the {@value #PATTERN} setting.
 */
@Component
@Slf4j
public class ExternalSecretResolver {

	/**
	 * Setting of the pattern of the allowed secret paths. Supported variables: <code>${service}</code>, such as
	 * <code>service:id</code>, <code>${plugin}</code>, such as <code>service:id:ldap</code>, <code>${node}</code>,
	 * the node holding the value or the subscribed node, such as <code>service:id:ldap:main</code>, and
	 * <code>${parameter}</code>, such as <code>service:id:ldap:url</code>.
	 */
	public static final String PATTERN = "ligoj.parameter.external.pattern";

	/**
	 * Default pattern of the allowed secret paths: a value references only the secrets of its own parameter, so a
	 * subscription value never reaches the secret of a node parameter.
	 */
	public static final String DEFAULT_PATTERN = "secret/data/ligoj/${parameter}";

	/**
	 * Cache of the resolved secrets.
	 */
	public static final String CACHE = "parameter-secrets";

	private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]*)}");

	/**
	 * Characters refused in a path or a field.
	 */
	private static final Pattern FORBIDDEN = Pattern.compile("[?%\\\\\\s\\p{Cntrl}]");

	/**
	 * Secret store, sharing the settings of the master password.
	 */
	VaultPasswordStore store = new VaultPasswordStore();

	@Autowired
	private ConfigurableEnvironment env;

	@Autowired
	private SystemConfigurationRepository repository;

	@Autowired
	private CryptoHelper cryptoHelper;

	@Autowired
	private ExternalSecretResolver self;

	/**
	 * Indicate the external secrets can be resolved.
	 *
	 * @return <code>true</code> when the connection of the master password is configured.
	 */
	public boolean isEnabled() {
		return store.isEnabled();
	}

	/**
	 * Return the raw value of a setting, without placeholder resolution: the first non-blank value among the property
	 * sources of the environment in their precedence order, then the database configuration, decrypted as needed.
	 *
	 * @param name The setting name, {@value #PATTERN}.
	 * @return The trimmed pattern. {@value #DEFAULT_PATTERN} when not defined.
	 */
	@CacheResult(cacheName = "configuration")
	public String getPattern(@CacheKey final String name) {
		return env.getPropertySources().stream().map(s -> s.getProperty(name)).filter(Objects::nonNull)
				.map(v -> StringUtils.trimToNull(v.toString())).filter(Objects::nonNull).findFirst()
				.or(() -> Optional.ofNullable(repository.findByName(name)).map(SystemConfiguration::getValue)
						.map(cryptoHelper::decryptAsNeeded).map(StringUtils::trimToNull))
				.orElse(DEFAULT_PATTERN);
	}

	/**
	 * Return the allowed path prefix of the references of a parameter of a node.
	 *
	 * @param node      The node holding the value, or the subscribed node.
	 * @param parameter The parameter.
	 * @return The normalized path prefix. <code>null</code> when a reference is not possible for this parameter.
	 */
	public String getPrefix(final String node, final Parameter parameter) {
		if (!isEnabled() || parameter.getType() != ParameterType.TEXT
				|| Boolean.FALSE.equals(parameter.getAvailableForExternal())) {
			return null;
		}
		return getScope(node, parameter.getId());
	}

	/**
	 * Return the scope of a parameter of a node: the pattern with substituted variables.
	 *
	 * @return The normalized scope, without trailing <code>/</code>. <code>null</code> for an unknown variable.
	 */
	private String getScope(final String node, final String parameter) {
		final var segments = node.split(":");
		final var values = Map.of("service", join(segments, 2), "plugin", join(segments, 3), "node", node, "parameter",
				parameter);
		final var matcher = VARIABLE.matcher(self.getPattern(PATTERN));
		final var result = new StringBuilder();
		while (matcher.find()) {
			final var value = values.get(matcher.group(1));
			if (value == null) {
				log.error("Unknown variable '{}' in the setting {}, every external parameter value is refused",
						matcher.group(1), PATTERN);
				return null;
			}
			matcher.appendReplacement(result, Matcher.quoteReplacement(value));
		}
		matcher.appendTail(result);
		return StringUtils.stripEnd(normalize(result.toString()), "/");
	}

	/**
	 * Return the first segments of a node identifier.
	 */
	private static String join(final String[] segments, final int count) {
		return String.join(":", Arrays.copyOf(segments, Math.min(count, segments.length)));
	}

	/**
	 * Return the given path without leading <code>/</code> and <code>v1/</code>.
	 */
	private static String normalize(final String path) {
		return Strings.CS.removeStart(StringUtils.stripStart(path, "/"), "v1/");
	}

	/**
	 * Check a reference of a parameter value.
	 *
	 * @param reference The reference, as <code>path</code> or <code>path#field</code>.
	 * @param node      The node holding the value, or the subscribed node.
	 * @param parameter The parameter identifier.
	 * @return The checked reference. <code>null</code> when the syntax is invalid, when the path is out of the scope, or
	 * when the path is the one of the master password.
	 */
	public ExternalReference check(final String reference, final String node, final String parameter) {
		final var value = StringUtils.trimToEmpty(reference);
		final var path = normalize(StringUtils.substringBefore(value, '#'));
		final var field = value.contains("#") ? StringUtils.substringAfter(value, '#')
				: StringUtils.substringAfterLast(parameter, ':');
		if (!isValidPath(path) || !isValid(field) || field.contains("/")) {
			return null;
		}
		final var scope = getScope(node, parameter);
		if (scope == null || !(path.equals(scope) || path.startsWith(scope + "/")) || path.equals(store.getPath())) {
			return null;
		}
		return new ExternalReference(path, field);
	}

	/**
	 * Indicate the path has only not empty, <code>.</code> or <code>..</code> segments and no refused character.
	 */
	private static boolean isValidPath(final String path) {
		return isValid(path)
				&& Arrays.stream(path.split("/", -1)).noneMatch(s -> s.isEmpty() || s.equals(".") || s.equals(".."));
	}

	/**
	 * Indicate the value is not empty and has no refused character.
	 */
	private static boolean isValid(final String value) {
		return !value.isEmpty() && !FORBIDDEN.matcher(value).find();
	}

	/**
	 * Return the value of a reference. The scope is checked before the cache lookup.
	 *
	 * @param reference The reference, as <code>path</code> or <code>path#field</code>.
	 * @param node      The node holding the value, or the subscribed node.
	 * @param parameter The parameter identifier.
	 * @return The trimmed and not blank value.
	 * @throws ExternalValueException <code>external-not-configured</code> when the connection is not configured,
	 *                           <code>external-scope</code> when the reference is not valid,
	 *                           <code>external-read</code> with the cause when the secret cannot be read.
	 */
	public String resolve(final String reference, final String node, final String parameter) {
		if (!isEnabled()) {
			throw new ExternalValueException("external-not-configured", parameter);
		}
		final var checked = check(reference, node, parameter);
		if (checked == null) {
			throw new ExternalValueException("external-scope", parameter);
		}
		try {
			return self.read(checked.path(), checked.field());
		} catch (final EncryptionInitializationException e) {
			throw new ExternalValueException("external-read", parameter, e.getMessage());
		}
	}

	/**
	 * Read a field of a secret, the result is cached. A failure is not cached.
	 *
	 * @param path  The checked path.
	 * @param field The checked field.
	 * @return The trimmed and not blank value.
	 * @throws EncryptionInitializationException When the value cannot be read or is blank. The message holds no secret.
	 */
	@CacheResult(cacheName = CACHE)
	public String read(@CacheKey final String path, @CacheKey final String field) {
		final var value = StringUtils.trimToNull(store.read(path, field));
		if (value == null) {
			throw new EncryptionInitializationException("field '" + field + "' is blank");
		}
		return value;
	}
}
