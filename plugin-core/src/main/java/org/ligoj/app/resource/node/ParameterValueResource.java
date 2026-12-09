/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.ligoj.app.api.SubscriptionMode;
import org.ligoj.app.dao.ParameterRepository;
import org.ligoj.app.dao.ParameterValueRepository;
import org.ligoj.app.dao.SubscriptionRepository;
import org.ligoj.app.iam.IamProvider;
import org.ligoj.app.iam.SimpleUserOrg;
import org.ligoj.app.model.*;
import org.ligoj.app.resource.project.ProjectHelper;
import org.ligoj.bootstrap.core.crypto.CryptoHelper;
import org.ligoj.bootstrap.core.resource.BusinessException;
import org.ligoj.bootstrap.core.security.SecurityHelper;
import org.ligoj.bootstrap.core.validation.ValidationJsonException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.Persistable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import javax.cache.annotation.CacheKey;
import javax.cache.annotation.CacheRemove;
import javax.cache.annotation.CacheResult;
import java.io.Serializable;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Criteria values Business Layer for entity {@link ParameterValue}
 */
@Service
@Transactional
@Produces(MediaType.APPLICATION_JSON)
@Path("/node")
public class ParameterValueResource {

	@Autowired
	private ParameterValueRepository repository;

	@Autowired
	private ParameterRepository parameterRepository;

	@Autowired
	private SubscriptionRepository subscriptionRepository;

	@Autowired
	private ProjectHelper projectHelper;

	@Autowired
	private NodeResource nodeResource;

	@Autowired
	private ParameterResource parameterResource;

	@Autowired
	private SecurityHelper securityHelper;

	@Autowired
	private CryptoHelper cryptoHelper;

	@Autowired
	private IamProvider[] iamProvider;

	@Autowired
	private CacheManager cacheManager;

	@Autowired
	private ExternalSecretResolver resolver;

	@Autowired
	private ParameterValueResource self;

	/**
	 * A checker configuration to check a value against the contract of the parameter.
	 */
	private final Map<ParameterType, BiConsumer<BasicParameterValueVo, Parameter>> typeToChecker = new EnumMap<>(
			ParameterType.class);

	/**
	 * A mapper configuration to parse parameter value to string.
	 */
	private static final Map<Function<BasicParameterValueVo, Object>, Function<Object, String>> TO_STRING = new HashMap<>();

	static {
		// To String mapping
		TO_STRING.put(BasicParameterValueVo::getBool, Object::toString);
		TO_STRING.put(BasicParameterValueVo::getDate, o -> String.valueOf(((Date) o).getTime()));
		TO_STRING.put(BasicParameterValueVo::getIndex, Object::toString);
		TO_STRING.put(BasicParameterValueVo::getInteger, Object::toString);
		TO_STRING.put(BasicParameterValueVo::getTags, o -> NodeHelper.toJSon(o).toUpperCase(Locale.ENGLISH));
		TO_STRING.put(BasicParameterValueVo::getSelections, NodeHelper::toJSon);
	}

	/**
	 * Default constructor initializing the type mappings.
	 */
	public ParameterValueResource() {
		typeToChecker.put(ParameterType.BOOL, (b, p) -> assertNotnull(b.getBool(), p.getId()));
		typeToChecker.put(ParameterType.DATE, (b, p) -> {
			assertNotnull(b.getDate(), p.getId());
			assertTrue(b.getDate().getTime() > 0, "Min", p.getId(), 0);
		});
		typeToChecker.put(ParameterType.INTEGER, this::checkInteger);
		typeToChecker.put(ParameterType.SELECT, this::checkSelect);
		typeToChecker.put(ParameterType.MULTIPLE, this::checkMultiple);
		typeToChecker.put(ParameterType.TAGS, this::checkTags);
		typeToChecker.put(ParameterType.TEXT, this::checkText);
	}

	/**
	 * {@link ParameterValue} JPA to business object transformer.
	 *
	 * @param entity The parameter value.
	 * @return The parameter value with parameter definition.
	 */
	public ParameterValueVo toVo(final ParameterValue entity) {
		final var vo = new ParameterValueVo();
		vo.copyAuditData(entity,
				(Function<String, SimpleUserOrg>) iamProvider[0].getConfiguration().getUserRepository()::toUser);
		vo.setId(entity.getId());
		vo.setParameter(NodeHelper.toVo(entity.getParameter()));

		// Map node
		if (entity.getNode() != null) {
			vo.setNode(NodeHelper.toVo(entity.getNode()));
		}

		// Map criteria value
		NodeHelper.parseValue(entity, vo);
		return vo;
	}

	/**
	 * Check optional but secure assertions.
	 */
	private void checkCompleteness(final BasicParameterValueVo vo, final Parameter parameter) {
		Arrays.stream(new Supplier<?>[]{vo::getText, vo::getBool, vo::getDate, vo::getIndex, vo::getInteger,
						vo::getTags, vo::getSelections}).map(Supplier::get).filter(Objects::nonNull).skip(1).findFirst()
				.ifPresent(_ -> {
					final var exception = new ValidationJsonException();
					exception.addError(parameter.getId(), "Too many values");
					throw exception;
				});
	}

	/**
	 * Delete a {@link ParameterValue}. A value can be deleted only where there is no subscription on the related node,
	 * or the related parameter is not mandatory.
	 *
	 * @param id The entity's identifier.
	 */
	public void delete(final int id) {
		// Check the value exist and related to a visible writable node
		final var value = findOneExpected(id);

		// Check the visible node can also be edited
		nodeResource.checkWritableNode(value.getNode().getId());

		// A mandatory parameter can be deleted only when there is no
		// subscription to the same node
		checkUnusedValue(value);

		// Deletion can be performed
		repository.deleteById(id);
	}

	/**
	 * Remove an entity from a specific cache.
	 */
	private void evict(final String cache, final Persistable<?> entity) {
		Optional.ofNullable(cacheManager.getCache(cache)).ifPresent(c -> c.evict(entity.getId()));
	}

	/**
	 * Update the given node parameter values. The old not updated values are deleted.
	 *
	 * @param values the parameter values to persist.
	 * @param node   The related node.
	 */
	public void update(final List<ParameterValueCreateVo> values, final Node node) {
		// Reject values targeting parameters that the parameter owner has
		// flagged as not available for node configuration. Untouched values
		// re-use the existing entity, so the constraint doesn't apply to them.
		checkAvailability(values.stream().filter(v -> !v.isUntouched()).toList(), false);

		// Build the old parameter values
		// Only the values of this node: the inherited values of the parent nodes are neither replaced nor deleted
		final var oldList = repository.getParameterValues(node.getId());
		final var oldMap = oldList.stream().filter(v -> node.getId().equals(v.getNode().getId()))
				.collect(Collectors.toMap(v -> v.getParameter().getId(), Function.identity()));

		// Build the target parameter values
		final var newParam = values.stream().map(v -> saveOrUpdate(oldMap, v, node.getId()))
				.filter(Objects::nonNull)
				.map(v -> {
					v.setNode(node);
					repository.saveAndFlush(v);
					return v.getParameter().getId();
				}).collect(Collectors.toSet());

		// Delete the existing but not provided values
		CollectionUtils.removeAll(oldMap.keySet(), newParam).stream().map(oldMap::get).forEach(repository::delete);

		// The values of this node are inherited by the child nodes and their subscriptions: rare change, full eviction
		Optional.ofNullable(cacheManager.getCache("node-parameters")).ifPresent(Cache::clear);
		Optional.ofNullable(cacheManager.getCache("subscription-parameters")).ifPresent(Cache::clear);
	}

	/**
	 * Create the given subscription parameter values. Value validity is checked.
	 *
	 * @param values       the parameter values to persist.
	 * @param subscription The related subscription.
	 */
	public void create(final List<ParameterValueCreateVo> values, final Subscription subscription) {
		checkAvailability(values, true);
		create(values, subscription.getNode().getId(), v -> v.setSubscription(subscription));
		evict("subscription-parameters", subscription);
	}

	/**
	 * Create the given node parameter values.
	 *
	 * @param values the parameter values to persist.
	 * @param node   The related node.
	 */
	public void create(final List<ParameterValueCreateVo> values, final Node node) {
		checkAvailability(values, false);
		create(values, node.getId(), v -> v.setNode(node));
		evict("node-parameters", node);
	}

	/**
	 * Reject values targeting parameters that the parameter owner flagged as not available in the given context.
	 * <p>
	 * Parameters carry two independent availability flags ({@link Parameter#getAvailableForSubscription()} and
	 * {@link Parameter#getAvailableForNode()}). A {@code null} value is treated as available — that's the migration
	 * default for legacy rows that pre-date the flags. Anything explicitly set to {@code false} rejects the call
	 * before any value is persisted, so the caller (subscribe wizard, node create / edit dialog) gets a deterministic
	 * 400 instead of a silently-dropped value.
	 *
	 * @param values          The values to validate. Already-resolved as create/update inputs; pass an empty list for
	 *                        a no-op.
	 * @param forSubscription {@code true} to test {@code availableForSubscription}; {@code false} to test
	 *                        {@code availableForNode}.
	 */
	private void checkAvailability(final List<ParameterValueCreateVo> values, final boolean forSubscription) {
		for (final var vo : values) {
			final var parameter = parameterRepository.findOneExpected(vo.getParameter());
			final var disabled = BooleanUtils.isFalse(forSubscription ? parameter.getAvailableForSubscription() : parameter.getAvailableForNode());
			if (disabled) {
				throw new ValidationJsonException(parameter.getId(),
						forSubscription ? "not-available-for-subscription" : "not-available-for-node");
			}
		}
	}

	private void create(final List<ParameterValueCreateVo> values, final String context,
			final Consumer<ParameterValue> preSave) {
		// Persist each not blank parameter
		values.stream().map(v -> createInternal(v, context)).filter(Objects::nonNull).forEach(v -> {
			// Link this value to the subscription
			preSave.accept(v);
			repository.saveAndFlush(v);
		});
	}

	/**
	 * Return a visible {@link ParameterValue} for the current user. Only values associated to a node are considered as
	 * valid values.
	 *
	 * @param id The entity's identifier.
	 * @return The visible {@link ParameterValue}.
	 */
	private ParameterValue findOneExpected(final int id) {
		return Optional.ofNullable(repository.findOneVisible(id, securityHelper.getLogin()))
				.orElseThrow(EntityNotFoundException::new);
	}

	/**
	 * Check the parameter value is not used in a subscription when the target value becomes <code>null</code> or empty.
	 *
	 * @param entity The {@link ParameterValue} entity to check.
	 */
	private void checkUnusedValue(final ParameterValue entity) {
		if (entity.getParameter().isMandatory()) {
			final var nb = subscriptionRepository.countByParameterValue(entity.getId());
			if (nb > 0) {
				throw new ValidationJsonException(entity.getParameter().getId(), "used-parameter-value",
						"subscriptions", nb);
			}
		}
	}

	/**
	 * Check transition and convert to ParameterValue.
	 *
	 * @param vo      new {@link ParameterValueCreateVo} to persist.
	 * @param context The node holding the value, or the subscribed node: the scope of an external value.
	 * @return corresponding entity.
	 */
	protected ParameterValue createInternal(final ParameterValueCreateVo vo, final String context) {
		return checkSaveOrUpdate(vo, parameterRepository.findOneExpected(vo.getParameter()), new ParameterValue(),
				context);
	}

	/**
	 * Check transition and convert to entity.
	 *
	 * @param vo        new {@link ParameterValueCreateVo} to be merged into the entity.
	 * @param parameter The resolved parameter related to the {@link ParameterValue}
	 * @param entity    The entity to update.
	 * @param context   The node holding the value, or the subscribed node: the scope of an external value.
	 * @return corresponding entity when accepted for update. <code>null</code> when all constraints are checked, but
	 * the target operation should be a deletion because of the empty value.
	 */
	private ParameterValue checkSaveOrUpdate(final ParameterValueCreateVo vo, final Parameter parameter,
			final ParameterValue entity, final String context) {
		checkValue(vo, parameter, context);
		entity.setData(toData(vo));
		entity.setParameter(parameter);
		entity.setExternal(vo.getExternal());

		// Handle the target empty data
		if (StringUtils.isBlank(entity.getData())) {
			// A blank parameter value must be deleted
			return null;
		}

		// Encrypt the data as needed, a reference is not a secret
		if (parameter.isSecured() && entity.getExternal() == null) {
			// Data need to be encrypted
			entity.setData(cryptoHelper.encryptAsNeeded(entity.getData()));
		}

		return entity;
	}

	/**
	 * Check a value against its parameter, or an external value against the rules of the references.
	 */
	private void checkValue(final BasicParameterValueVo vo, final Parameter parameter, final String context) {
		if (vo.getExternal() == null) {
			checkConstraints(vo, parameter);
		} else {
			// The reference replaces the constraints of the value
			checkExternal(vo, parameter, context);
		}
		checkCompleteness(vo, parameter);
	}

	/**
	 * Check an external value: a supported source, a text parameter accepting references, a configured secret
	 * manager, and a reference in the scope of the context node.
	 */
	private void checkExternal(final BasicParameterValueVo vo, final Parameter parameter, final String context) {
		final String rule;
		if (!ParameterValue.EXTERNAL_MASTER.equals(vo.getExternal())) {
			rule = "external-source";
		} else if (parameter.getType() != ParameterType.TEXT) {
			rule = "external-type";
		} else if (BooleanUtils.isFalse(parameter.getAvailableForExternal())) {
			rule = "not-available-for-external";
		} else if (!resolver.isEnabled()) {
			rule = "external-not-configured";
		} else if (resolver.check(vo.getText(), context, parameter.getId()) == null) {
			rule = "external-scope";
		} else {
			return;
		}
		throw new ValidationJsonException(parameter.getId(), rule);
	}

	/**
	 * Check the parameter is related to the given node.
	 *
	 * @param parameter The parameter to check.
	 * @param node      The node scope the parameter must be related to.
	 */
	public void checkOwnership(final Parameter parameter, final Node node) {
		if (!equalsOrParentOf(parameter.getOwner(), node)) {
			// This parameter is detached from the node's hierarchy
			throw new BusinessException("invalid-parameter-node-ownership", "parameter", parameter.getId(), "node",
					node.getId());
		}
	}

	private boolean equalsOrParentOf(final Node parent, final Node node) {
		return node.equals(parent) || node.isRefining() && equalsOrParentOf(parent, node.getRefined());
	}

	/**
	 * Return non secured parameters values related to the subscription. Secured parameters are not returned.
	 *
	 * @param subscription The subscription identifier.
	 * @return non-secured associated parameters values. Key of returned map is the identifier of
	 * {@link org.ligoj.app.model.Parameter}
	 */
	public Map<String, String> getNonSecuredSubscriptionParameters(final int subscription) {
		return toMapValues(repository.findAllSecureBySubscription(subscription));
	}

	/**
	 * Return all parameters values related to the subscription. Secured (encrypted) parameters are decrypted, external
	 * values are resolved.
	 *
	 * @param subscription The subscription identifier.
	 * @return all associated parameters values. Key of returned map is the identifier of
	 * {@link org.ligoj.app.model.Parameter}
	 * @throws BusinessException When an external value cannot be resolved.
	 */
	public Map<String, String> getSubscriptionParameters(final int subscription) {
		return resolve(self.getSubscriptionParameterData(subscription));
	}

	/**
	 * Return all stored parameters values related to the subscription, the result is cached. Secured (encrypted)
	 * parameters are decrypted, external values are not resolved.
	 *
	 * @param subscription The subscription identifier.
	 * @return all associated parameters values. Key of returned map is the identifier of
	 * {@link org.ligoj.app.model.Parameter}
	 */
	@CacheResult(cacheName = "subscription-parameters")
	public Map<String, ParameterData> getSubscriptionParameterData(@CacheKey final int subscription) {
		return toDataMap(repository.findAllBySubscription(subscription));
	}

	/**
	 * Return the value of a parameter value entity: decrypted as needed, resolved when external.
	 *
	 * @param value The parameter value.
	 * @return The trimmed value. <code>null</code> when blank.
	 * @throws BusinessException When an external value cannot be resolved.
	 */
	public String toValue(final ParameterValue value) {
		return Optional.ofNullable(toParameterData(value)).map(d -> resolve(value.getParameter().getId(), d))
				.orElse(null);
	}

	/**
	 * Return the stored data of a parameter value: decrypted as needed, trimmed, with the context of an external value.
	 *
	 * @return The data. <code>null</code> when blank.
	 */
	private ParameterData toParameterData(final ParameterValue value) {
		final var external = value.getExternal();
		final var data = StringUtils.trimToNull(value.getParameter().isSecured() || external != null
				? cryptoHelper.decryptAsNeeded(value.getData()) : value.getData());
		if (data == null || external == null) {
			return data == null ? null : new ParameterData(data, null, null);
		}
		final var holder = value.getNode() == null ? value.getSubscription().getNode() : value.getNode();
		return new ParameterData(data, external, holder.getId());
	}

	/**
	 * Transform {@link List} to {@link Map} of stored data, where key is the parameter identifier. Blank values are
	 * ignored.
	 */
	private Map<String, ParameterData> toDataMap(final List<ParameterValue> values) {
		final Map<String, ParameterData> result = new HashMap<>();
		values.forEach(value -> Optional.ofNullable(toParameterData(value))
				.ifPresent(d -> result.put(value.getParameter().getId(), d)));
		return result;
	}

	/**
	 * Return the values of the given stored data, external values being resolved.
	 */
	private Map<String, String> resolve(final Map<String, ParameterData> data) {
		final Map<String, String> result = new HashMap<>();
		data.forEach((parameter, value) -> result.put(parameter, resolve(parameter, value)));
		return result;
	}

	/**
	 * Return the value of the given stored data, resolved when external.
	 */
	private String resolve(final String parameter, final ParameterData data) {
		return data.external() == null ? data.value() : resolver.resolve(data.value(), data.context(), parameter);
	}

	/**
	 * Transform {@link List} to {@link Map} where key is the parameter identifier. Secured parameters are decrypted,
	 * external values are resolved, blank values are ignored.
	 *
	 * @param values The parameters list.
	 * @return the corresponding key/values. Never <code>null</code>.
	 * @throws BusinessException When an external value cannot be resolved.
	 */
	Map<String, String> toMapValues(final List<ParameterValue> values) {
		return resolve(toDataMap(values));
	}

	private ParameterValue saveOrUpdate(final Map<String, ParameterValue> existing,
			final ParameterValueCreateVo value, final String context) {
		if (value.isUntouched()) {
			// Untouched value, keep the previous value but must exist
			return Optional.ofNullable(existing.get(value.getParameter())).orElseThrow(
					() -> new BusinessException(BusinessException.KEY_UNKNOWN_ID, "parameter", value.getParameter()));
		}

		// Updated or created value
		final var entity = existing.get(value.getParameter());
		if (entity == null) {
			// Need to parse and recreate the value
			return createInternal(value, context);
		}

		// Update mode
		return checkSaveOrUpdate(value, entity.getParameter(), entity, context);
	}

	/**
	 * Delete all parameter values associated to given subscription.
	 *
	 * @param subscription the associated subscription to delete.
	 */
	@CacheRemove(cacheName = "subscription-parameters")
	public void deleteBySubscription(@CacheKey final int subscription) {
		repository.deleteAll(repository.findAllBy("subscription.id", subscription));
	}

	/**
	 * Delete all parameter values associated to given node. This includes the related subscriptions parameter values.
	 *
	 * @param node The parent node.
	 */
	@CacheRemove(cacheName = "node-parameters")
	public void deleteByNode(@CacheKey final String node) {
		repository.deleteByNode(node);
	}

	/**
	 * Return the parameter values associated to the given node. Not exposed as web-service, contains secured data and
	 * resolved external values.
	 *
	 * @param node the node identifier.
	 * @return the parameters of given node as {@link Map}.
	 * @throws BusinessException When an external value cannot be resolved.
	 */
	public Map<String, String> getNodeParameters(final String node) {
		return resolve(self.getNodeParameterData(node));
	}

	/**
	 * Return the stored parameter values associated to the given node, the result is cached. Not exposed as
	 * web-service, contains secured data. External values are not resolved.
	 *
	 * @param node the node identifier.
	 * @return the parameters of given node as {@link Map}.
	 */
	@org.springframework.transaction.annotation.Transactional(readOnly = true)
	@CacheResult(cacheName = "node-parameters")
	public Map<String, ParameterData> getNodeParameterData(@CacheKey final String node) {
		return toDataMap(repository.getParameterValues(node));
	}

	/**
	 * Return the parameter values a node would have once saved with the given form values, without persisting anything:
	 * the values inherited from the parent nodes, then the given values. An untouched value keeps the value stored for
	 * this node; a stored value no longer given is dropped, as a save would delete it. The values are checked as a save
	 * would. The secured values are decrypted: the result must never reach a response or a log.
	 *
	 * @param node   The node identifier, saved or not yet.
	 * @param values The form values of this node.
	 * @return The parameter values keyed by parameter identifier. Never <code>null</code>.
	 */
	public Map<String, String> toCheckParameters(final String node, final List<ParameterValueCreateVo> values) {
		checkAvailability(values.stream().filter(v -> !v.isUntouched()).toList(), false);
		final var all = repository.getParameterValues(node);
		final var result = toMapValues(all.stream().filter(v -> !node.equals(v.getNode().getId())).toList());
		final var stored = toDataMap(all.stream().filter(v -> node.equals(v.getNode().getId())).toList());
		for (final var value : values) {
			final String data;
			if (value.isUntouched()) {
				// Untouched value, keep the stored value but must exist, as a save would
				data = resolve(value.getParameter(), Optional.ofNullable(stored.get(value.getParameter())).orElseThrow(
						() -> new BusinessException(BusinessException.KEY_UNKNOWN_ID, "parameter", value.getParameter())));
			} else {
				final var parameter = parameterRepository.findOneExpected(value.getParameter());
				checkValue(value, parameter, node);
				data = value.getExternal() == null ? toData(value)
						: resolver.resolve(toData(value), node, parameter.getId());
			}
			// A blank value is deleted by a save
			if (StringUtils.isNotBlank(data)) {
				result.put(value.getParameter(), data);
			}
		}
		return result;
	}

	/**
	 * Return all node parameter definitions where a value is expected to be provided to the final subscription. When
	 * defined, the current value is specified. The secured values are returned with value <code>-secured-</code>.
	 *
	 * @param node The node identifier.
	 * @param mode Subscription mode.
	 * @return All parameter definitions where a value is expected to be attached to the final subscription in given
	 * mode.
	 */
	@GET
	@Path("{node:service:.+}/parameter-value/{mode}")
	public List<ParameterNodeVo> getNodeParameters(@PathParam("node") final String node,
			@PathParam("mode") final SubscriptionMode mode) {
		return getNodeParameters(node, mode, false);
	}

	/**
	 * Return all node parameter definitions where a value is expected to be provided to the final subscription. When
	 * defined, the current value is specified. The secured values are decrypted. Only for administrator roles.
	 *
	 * @param node The node identifier.
	 * @param mode Subscription mode.
	 * @return All parameter definitions where a value is expected to be attached to the final subscription in given
	 * mode.
	 */
	@GET
	@PreAuthorize("hasAuthority('" + SecurityHelper.ADMIN + "')")
	@Path("{node:service:.+}/parameter-value/{mode}/secured")
	public List<ParameterNodeVo> getNodeParametersSecured(@PathParam("node") final String node,
			@PathParam("mode") final SubscriptionMode mode) {
		// Also checked here: the method security may not be enabled by the application
		if (!securityHelper.isAdmin()) {
			throw new AccessDeniedException("Administrator only");
		}
		return getNodeParameters(node, mode, true);
	}

	/**
	 * Return all node parameter definitions where a value is expected to be provided to the final subscription. When
	 * defined, the current value is specified.
	 *
	 * @param node      The node identifier.
	 * @param mode      Subscription mode.
	 * @param unsecured When <code>true</code>, values are unsecured in the output.
	 * @return All parameter definitions where a value is expected to be attached to the final subscription in given
	 * mode.
	 */
	private List<ParameterNodeVo> getNodeParameters(final String node,
			final SubscriptionMode mode, final boolean unsecured) {
		final var parameters = parameterResource.getNotProvidedAndAssociatedParameters(node, mode);
		final var values = repository.getParameterValues(node).stream()
				.collect(Collectors.toMap(v -> v.getParameter().getId(), Function.identity()));
		// Drop parameters that are not available at node level. The flag
		// defaults to `true` in the VO (legacy rows have null), so this
		// filter only strips parameters whose owner explicitly opted out
		// — e.g. `service:id:group` which only makes sense per-subscription.
		return parameters.stream().filter(p -> !Boolean.FALSE.equals(p.getAvailableForNode())).map(p -> {
			final var vo = new ParameterNodeVo();
			vo.setParameter(p);
			if (values.containsKey(p.getId())) {
				final var value = values.get(p.getId());
				if (value.getExternal() != null) {
					// A reference is not a secret, shown as is to the editor
					vo.setText(cryptoHelper.decryptAsNeeded(value.getData()));
					vo.setExternal(value.getExternal());
				} else if (p.isSecured()) {
					// Value may be an encrypted string
					if (unsecured) {
						vo.setText(cryptoHelper.decryptAsNeeded(values.get(p.getId()).getData()));
					} else {
						// Secured parameter value must not be returned
						vo.setText("-secured-");
					}
				} else {
					// Return the parsed typed value
					NodeHelper.parseValue(values.get(p.getId()), vo);
				}
			}
			return vo;
		}).toList();
	}

	/**
	 * Returns the non-secured values of the given parameter used by the subscriptions of the given project to the given
	 * node or one of its children.
	 *
	 * @param node      The node identifier subscribed, or one of its parents.
	 * @param project   Project identifier
	 * @param parameter The id of the parameter.
	 * @param criteria  The criteria the value data must contain, case-insensitive.
	 * @return The matching {@link ParameterValueVo}, ordered by data then identifier.
	 */
	@GET
	@Path("{project:\\d+}/{parameter}/{node:service:.+}/{criteria}")
	public Collection<ParameterValueVo> findAll(@PathParam("project") final int project,
			@PathParam("parameter") final String parameter, @PathParam("node") final String node,
			@PathParam("criteria") final String criteria) {
		projectHelper.checkVisible(project);
		return repository.findAll(node, parameter, project, criteria).stream().map(this::toVo).toList();
	}


	/**
	 * Return the data String from the true data value.
	 *
	 * @param vo The object to convert.
	 * @return The String data to persist.
	 */
	public static String toData(final BasicParameterValueVo vo) {
		return StringUtils.trimToNull(TO_STRING.entrySet().stream().filter(e -> e.getKey().apply(vo) != null)
				.findFirst().map(e -> e.getValue().apply(e.getKey().apply(vo))).orElse(vo.getText()));
	}

	/**
	 * Check the data constraints of the given value against the given parameter definition.
	 */
	void checkConstraints(final BasicParameterValueVo vo, final Parameter parameter) {
		typeToChecker.get(parameter.getType()).accept(vo, parameter);
	}

	/**
	 * Check tags
	 */
	private void checkTags(final BasicParameterValueVo vo, final Parameter parameter) {
		assertNotnull(vo.getTags(), parameter.getId());
		vo.getTags().forEach(tag -> assertTrue(StringUtils.isNotBlank(tag), "NotBlank", parameter.getId()));
	}

	/**
	 * Check multiple selection
	 */
	private void checkMultiple(final BasicParameterValueVo vo, final Parameter parameter) {
		assertNotnull(vo.getSelections(), parameter.getId());
		final var multiple = NodeHelper.toListString(parameter.getData());

		// Check each index
		vo.getSelections().forEach(i -> checkArrayBound(i, multiple.size(), parameter));
	}

	/**
	 * Check simple selection
	 */
	private void checkSelect(final BasicParameterValueVo vo, final Parameter parameter) {
		assertNotnull(vo.getIndex(), parameter.getId());
		final var single = NodeHelper.toListString(parameter.getData());

		// Check the index
		checkArrayBound(vo.getIndex(), single.size(), parameter);
	}

	/**
	 * Check the bounds
	 */
	private void checkArrayBound(final int value, final int size, final Persistable<String> parameter) {
		checkMin(value, 0, parameter);
		checkMax(value, size - 1, parameter);
	}

	/**
	 * Check the bounds
	 */
	private void checkMin(final int value, final int min, final Persistable<String> parameter) {
		assertTrue(value >= min, Min.class.getName(), parameter.getId(), min);
	}

	/**
	 * Check the bounds
	 */
	private void checkMax(final int value, final int max, final Persistable<String> parameter) {
		assertTrue(value <= max, Max.class.getName(), parameter.getId(), max);
	}

	/**
	 * Check integer
	 */
	private void checkInteger(final BasicParameterValueVo vo, final Parameter parameter) {
		assertNotnull(vo.getInteger(), parameter.getId());
		final var minMax = NodeHelper.toMapInteger(parameter.getData());
		// Check maximal value
		Optional.ofNullable(minMax.get("max")).ifPresent(m -> checkMax(vo.getInteger(), m, parameter));

		// Check minimal value
		Optional.ofNullable(minMax.get("min")).ifPresent(m -> checkMin(vo.getInteger(), m, parameter));
	}

	/**
	 * Check text
	 */
	private void checkText(final BasicParameterValueVo vo, final Parameter parameter) {
		// Check the value if not empty
		if (StringUtils.isNotBlank(vo.getText()) && StringUtils.isNotBlank(parameter.getData())) {
			// Check the pattern if present
			final var stringProperties = NodeHelper.toMapString(parameter.getData());
			final var patternString = stringProperties.get("pattern");
			if (StringUtils.isNotBlank(patternString)) {
				// Pattern is provided, check the string
				final var pattern = Pattern.compile(patternString);
				assertTrue(pattern.matcher(vo.getText()).matches(),
						jakarta.validation.constraints.Pattern.class.getSimpleName(), parameter.getId(), "regexp",
						pattern.pattern());
			}
		}
	}

	/**
	 * Check is <code>true</code>
	 */
	private void assertTrue(final boolean valid, final String error, final String property,
			final Serializable... args) {
		if (!valid) {
			throw new ValidationJsonException(property, error, args);
		}
	}

	/**
	 * Check not <code>null</code>
	 */
	private void assertNotnull(final Object value, final String property, final Serializable... args) {
		assertTrue(value != null, "NotNull", property, args);
	}

}
