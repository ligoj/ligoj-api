/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import org.jasypt.encryption.StringEncryptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.AbstractAppTest;
import org.ligoj.app.api.SubscriptionMode;
import org.ligoj.app.dao.NodeRepository;
import org.ligoj.app.dao.ParameterRepository;
import org.ligoj.app.dao.SubscriptionRepository;
import org.ligoj.app.dao.ParameterValueRepository;
import org.ligoj.app.dao.ProjectRepository;
import org.ligoj.app.model.*;
import org.ligoj.app.resource.node.sample.BugTrackerResource;
import org.ligoj.app.resource.node.sample.BuildResource;
import org.ligoj.app.resource.node.sample.JiraBaseResource;
import org.ligoj.bootstrap.MatcherUtil;
import org.mockito.Mockito;
import org.ligoj.bootstrap.core.resource.BusinessException;
import org.ligoj.bootstrap.core.resource.TechnicalException;
import org.ligoj.bootstrap.core.validation.ValidationJsonException;
import org.ligoj.bootstrap.model.system.SystemRole;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ParameterValueResource} test cases.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
@Rollback
@Transactional
class ParameterValueResourceTest extends AbstractAppTest {

	@Autowired
	private ParameterValueRepository repository;

	@Autowired
	private ParameterRepository parameterRepository;

	@Autowired
	private ParameterValueResource resource;

	@Autowired
	private ProjectRepository projectRepository;

	@Autowired
	private StringEncryptor encryptor;

	@Autowired
	private ExternalSecretResolver resolver;

	@Autowired
	private SubscriptionRepository subscriptionRepository;

	@Autowired
	private NodeRepository nodeRepository;

	@AfterEach
	void restoreStore() {
		ExternalSecretResolverTest.restoreStore(resolver);
	}

	@BeforeEach
	void prepare() throws IOException {
		persistEntities("csv",
				new Class<?>[]{Node.class, Parameter.class, Project.class, Subscription.class, ParameterValue.class},
				StandardCharsets.UTF_8);
		persistSystemEntities();

		// For JPA coverage
		//noinspection ResultOfMethodCallIgnored
		repository.findAll().getFirst().getSubscription();
	}

	private void assertValue(final String name, final String value) {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne(name).getId());
		parameterValue.setText(value);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");

		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals(value, entity.getData());
	}

	@Test
	void createText() {
		assertValue("c_2", "value");
	}

	@Test
	void createSecured() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("service:bt:jira:jdbc-url").getId());
		parameterValue.setText("value");
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertTrue(entity.toString().contains("id=service:bt:jira:jdbc-url"));
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertNotEquals("value", entity.getData());
		Assertions.assertEquals("value", encryptor.decrypt(entity.getData()));
	}

	@Test
	void createAlreadySecured() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("service:bt:jira:jdbc-url").getId());
		parameterValue.setText(encryptor.encrypt("value"));
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");

		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertNotEquals("value", entity.getData());
		Assertions.assertEquals(parameterValue.getText(), entity.getData());
		Assertions.assertEquals("value", encryptor.decrypt(entity.getData()));
	}

	@Test
	void createTextPattern() {
		assertValue("c_17", "va-l-u-9e");
	}

	@Test
	void createTextEmptyPattern() {
		assertValue("c_170", "va-l-u-9e");
	}

	@Test
	void createTextPatternFailed() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_17").getId());
		parameterValue.setText("1a");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createTextEmpty() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_17").getId());
		Assertions.assertNull(resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createIndex() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_3").getId());
		parameterValue.setIndex(1);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals("1", entity.getData());
	}

	private void createIndexError(final String name, final Integer index) {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne(name).getId());
		parameterValue.setIndex(index);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	private void createNull(final String name) {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne(name).getId());
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createIndexNull() {
		createNull("c_3");
	}

	@Test
	void createIndexMin() {
		createIndexError("c_3", -1);
	}

	@Test
	void createIndexMax() {
		createIndexError("c_3", 3);
	}

	@Test
	void createInteger() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_4").getId());
		parameterValue.setInteger(1);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals("1", entity.getData());
	}

	@Test
	void createIntegerNoConstraint() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_19").getId());
		parameterValue.setInteger(-100);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals("-100", entity.getData());
	}

	private void createIntegerError(final String name, final Integer integer) {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne(name).getId());
		parameterValue.setInteger(integer);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createIntegerNull() {
		createNull("c_4");
	}

	@Test
	void createIntegerMin() {
		createIntegerError("c_4", -1);
	}

	@Test
	void createIntegerMax() {
		createIntegerError("c_4", 100);
	}

	@Test
	void createMissingProject() {
		createIntegerError("c_4", 0);
	}

	@Test
	void createBoolean() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_5").getId());
		parameterValue.setBool(Boolean.TRUE);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals(parameterValue.getBool().toString(), entity.getData());
	}

	@Test
	void createBooleanNull() {
		createNull("c_5");
	}

	@Test
	void createDate() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_6").getId());
		parameterValue.setDate(new Date());
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals(String.valueOf(parameterValue.getDate().getTime()), entity.getData());
	}

	@Test
	void createDateInvalid() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_6").getId());
		final var date = new Date();
		date.setTime(0);
		parameterValue.setDate(date);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createDateNull() {
		createNull("c_6");
	}

	@Test
	void createTags() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_22").getId());
		final List<String> tags = new ArrayList<>();
		tags.add("value_1");
		tags.add("value_X");
		parameterValue.setTags(tags);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals("[\"VALUE_1\",\"VALUE_X\"]", entity.getData());
	}

	@Test
	void createTagsEmpty() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_22").getId());
		final List<String> tags = new ArrayList<>();
		tags.add("\t");
		parameterValue.setTags(tags);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createTagsNull() {
		createNull("c_22");
	}

	@Test
	void createMultiple() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_23").getId());
		final List<Integer> tags = new ArrayList<>();
		tags.add(1);
		tags.add(2);
		parameterValue.setSelections(tags);
		final var entity = resource.createInternal(parameterValue, "service:bt:jira:6");
		Assertions.assertEquals(parameterValue.getParameter(), entity.getParameter().getId());
		Assertions.assertEquals("[1,2]", entity.getData());
	}

	@Test
	void createMultipleNull() {
		createNull("c_23");
	}

	@Test
	void createMultipleInvalidIndex1() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_23").getId());
		final List<Integer> tags = new ArrayList<>();
		tags.add(-1);
		parameterValue.setSelections(tags);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createMultipleInvalidIndex2() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_23").getId());
		final List<Integer> tags = new ArrayList<>();
		tags.add(8);
		parameterValue.setSelections(tags);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createTooManyValues() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_23").getId());
		final List<Integer> tags = new ArrayList<>();
		parameterValue.setSelections(tags);
		parameterValue.setText("ignore but dirty");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.createInternal(parameterValue, "service:bt:jira:6"));
	}

	@Test
	void createSelectJSonError() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setParameter(parameterRepository.findOne("c_22").getId());
		@SuppressWarnings("unchecked") final List<String> badList = mock(List.class);
		when(badList.isEmpty()).thenReturn(Boolean.FALSE);
		when(badList.iterator()).thenThrow(new IllegalStateException());
		parameterValue.setTags(badList);
		Assertions.assertThrows(TechnicalException.class, () -> ParameterValueResource.toData(parameterValue));
	}

	@Test
	void findText() {
		final var parameter = parameterRepository.findOne("c_2");
		final var parameterValueEntity = newParameterValue("value", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals(parameterValueEntity.getData(), valueVo.getText());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findInteger() {
		final var parameter = parameterRepository.findOne("c_4");
		final var parameterValueEntity = newParameterValue("1", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals(1, valueVo.getInteger().intValue());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findIntegerNoData() {
		final var parameter = parameterRepository.findOne("c_4");
		parameter.setData(null);
		final var parameterValueEntity = newParameterValue("1", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals(1, valueVo.getInteger().intValue());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findSelect() {
		final var parameter = parameterRepository.findOne("c_3");
		final var parameterValueEntity = newParameterValue("1", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals(1, valueVo.getIndex().intValue());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findBool() {
		final var parameter = parameterRepository.findOne("c_5");
		final var parameterValueEntity = newParameterValue(Boolean.TRUE.toString(), parameter);
		em.persist(parameterValueEntity);
		em.flush();
		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertTrue(valueVo.getBool());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findDate() {
		final var parameter = parameterRepository.findOne("c_6");
		final var parameterValueEntity = newParameterValue(String.valueOf(new Date().getTime()), parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertTrue(valueVo.getParameter().isMandatory());
		Assertions.assertEquals(parameterValueEntity.getData(), String.valueOf(valueVo.getDate().getTime()));
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findMultiple() {
		final var parameter = parameterRepository.findOne("c_23");
		final var parameterValueEntity = newParameterValue("[0,2]", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals("[0, 2]", valueVo.getSelections().toString());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findTags() {
		final var parameter = parameterRepository.findOne("c_22");
		final var parameterValueEntity = newParameterValue("[\"A\",\"B\"]", parameter);
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals("[A, B]", valueVo.getTags().toString());
		Assertions.assertNotNull(valueVo.getCreatedDate());
		Assertions.assertNotNull(valueVo.getCreatedBy());
	}

	@Test
	void findWithNode() {
		final var parameter = parameterRepository.findOne("c_20");
		final var parameterValueEntity = newParameterValue("true", parameter);
		parameterValueEntity.setNode(em.find(Node.class, "service:bt:jira:6"));
		em.persist(parameterValueEntity);
		em.flush();

		final var valueVo = resource.toVo(parameterValueEntity);
		Assertions.assertEquals(parameter.getId(), valueVo.getParameter().getId());
		Assertions.assertEquals("service:bt:jira:6", valueVo.getNode().getId());
	}

	@Test
	void findInvalidJSonData() {
		final var parameter = parameterRepository.findOne("c_22");
		final var parameterValueEntity = newParameterValue("'", parameter);
		Assertions.assertThrows(TechnicalException.class, () -> resource.toVo(parameterValueEntity));
	}

	@Test
	void findSelectJSonError() {
		final var parameter = parameterRepository.findOne("c_4");
		parameter.setData("'{");
		final var parameterValueEntity = newParameterValue("'", parameter);
		Assertions.assertThrows(TechnicalException.class, () -> resource.toVo(parameterValueEntity));
	}

	private SystemRole newUser(final String name, final int id) {
		final var user = new SystemRole();
		user.setName(name);
		user.setId(id);
		return user;
	}

	private ParameterValue newParameterValue(final String data, final Parameter parameter) {
		final var parameterValueEntity = new ParameterValue();
		parameterValueEntity.setParameter(parameter);
		parameterValueEntity.setData(data);
		return parameterValueEntity;
	}

	/**
	 * Create a new {@link ParameterValue} linked to a new {@link Node} without subscription.
	 */
	private ParameterValue newParameterValue() {
		final var node = new Node();
		node.setName("create-test");
		node.setId("service:kpi:sonar:temp");
		node.setRefined(em.find(Node.class, "service:kpi:sonar"));
		em.persist(node);
		final var value = new ParameterValue();
		value.setParameter(em.find(Parameter.class, "service:kpi:sonar:user"));
		value.setData("user");
		value.setNode(node);
		em.persist(value);
		em.flush();
		em.clear();
		return value;
	}

	@Test
	void toMap() {
		final List<SystemRole> values = new ArrayList<>();
		values.add(newUser("u1", 1));
		values.add(newUser("u2", 2));
		final Map<Integer, SystemRole> valuesAsMap = NodeHelper.toMap(values);
		Assertions.assertEquals(2, valuesAsMap.size());
		Assertions.assertEquals("u1", valuesAsMap.get(1).getName());
		Assertions.assertEquals("u2", valuesAsMap.get(2).getName());
	}

	@Test
	void toMapValues() {
		final List<ParameterValue> values = new ArrayList<>();
		final var p1 = new Parameter();
		p1.setId("p1");
		final var p2 = new Parameter();
		p2.setId("p2");
		values.add(newParameterValue("u1", p1));
		values.add(newParameterValue("u2", p2));
		final var valuesAsMap = resource.toMapValues(values);
		Assertions.assertEquals(2, valuesAsMap.size());
		Assertions.assertEquals("u1", valuesAsMap.get("p1"));
		Assertions.assertEquals("u2", valuesAsMap.get("p2"));
	}

	@Test
	void getNonSecuredParameters() {
		final var parameters = resource.getNonSecuredSubscriptionParameters(getSubscription("MDA"));
		Assertions.assertNull(parameters.get("service:bt:jira:jdbc-user"));
		Assertions.assertNull(parameters.get("service:bt:jira:jdbc-password"));
		Assertions.assertNull(parameters.get("service:bt:jira:jdbc-url"));
		Assertions.assertNull(parameters.get("service:bt:jira:jdbc-driver"));
		Assertions.assertNull(parameters.get("service:bt:jira:user"));
		Assertions.assertNull(parameters.get("service:bt:jira:password"));
		Assertions.assertEquals("10074", parameters.get("service:bt:jira:project"));
		Assertions.assertEquals("MDA", parameters.get("service:bt:jira:pkey"));
		Assertions.assertEquals("http://localhost:8120", parameters.get("service:bt:jira:url"));
	}

	@Test
	void getParametersWithFilteredNull() {
		final var parameters = resource.getSubscriptionParameters(getSubscription("MDA"));
		// User and password are empty, so not returned
		Assertions.assertEquals(5, parameters.size());
		Assertions.assertEquals("jdbc:hsqldb:mem:dataSource", parameters.get("service:bt:jira:jdbc-url"));
		Assertions.assertEquals("org.hsqldb.jdbc.JDBCDriver", parameters.get("service:bt:jira:jdbc-driver"));
		Assertions.assertEquals("10074", parameters.get("service:bt:jira:project"));
		Assertions.assertEquals("MDA", parameters.get("service:bt:jira:pkey"));
		Assertions.assertEquals("http://localhost:8120", parameters.get("service:bt:jira:url"));
	}

	@Test
	void getParameters() {
		final var parameters = resource.getSubscriptionParameters(getSubscription("Jupiter", BuildResource.SERVICE_KEY));
		Assertions.assertEquals(4, parameters.size());
		Assertions.assertEquals("junit", parameters.get("service:build:jenkins:user"));
		Assertions.assertEquals("http://localhost:8120", parameters.get("service:build:jenkins:url"));
		Assertions.assertEquals("secret", parameters.get("service:build:jenkins:api-token"));
		Assertions.assertEquals("ligoj-bootstrap", parameters.get("service:build:jenkins:job"));
	}

	@Test
	void deleteBySubscription() {
		final var subscription = getSubscription("MDA");

		// There are 5 parameters from the node, and 2 from the subscription
		Assertions.assertEquals(7, repository.findAllBySubscription(subscription).size());
		resource.deleteBySubscription(subscription);
		em.flush();
		em.clear();

		// Check there are only 5 parameters, and only from the node
		final var parameters = repository.findAllBySubscription(subscription);
		Assertions.assertEquals(5, parameters.size());
		Assertions.assertEquals(5,
				parameters.stream().map(ParameterValue::getSubscription).filter(Objects::isNull).count());
	}

	@Test
	void createInternal() {
		em.createQuery("DELETE FROM Parameter WHERE id LIKE ?1").setParameter(1, "c_%").executeUpdate();

		final List<ParameterValueCreateVo> parameters = new ArrayList<>();
		final var parameterValueEditionVo = new ParameterValueCreateVo();
		parameterValueEditionVo.setParameter(JiraBaseResource.PARAMETER_PROJECT);
		parameterValueEditionVo.setInteger(10074);
		parameters.add(parameterValueEditionVo);
		final var node = new Node();
		node.setName("create-test");
		node.setId("create-test-id");
		em.persist(node);
		em.flush();
		em.clear();
		resource.create(parameters, node);

		em.flush();
		em.clear();

		final var values = repository.findAllBy("node.id", "create-test-id");
		Assertions.assertEquals(1, values.size());
		Assertions.assertEquals("10074", values.getFirst().getData());
		Assertions.assertEquals(JiraBaseResource.PARAMETER_PROJECT, values.getFirst().getParameter().getId());
	}

	@Test
	void deleteNotExist() {
		Assertions.assertThrows(EntityNotFoundException.class, () -> resource.delete(-1));
	}

	@Test
	void deleteNotVisible() {
		initSpringSecurityContext("any");
		final var id = repository.findBy("parameter.id", "service:kpi:sonar:user").getId();
		Assertions.assertThrows(EntityNotFoundException.class, () -> resource.delete(id));
	}

	@Test
	void deleteNotExists() {
		final var id = repository.findBy("parameter.id", "service:kpi:sonar:project").getId();
		Assertions.assertThrows(EntityNotFoundException.class, () -> resource.delete(id));
	}

	@Test
	void deleteMandatoryUsed() {
		final var id = repository.findBy("parameter.id", "service:kpi:sonar:user").getId();
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.delete(id));
	}

	@Test
	void deleteMandatoryUnused() {
		final var value = newParameterValue();
		Assertions.assertTrue(repository.existsById(value.getId()));
		resource.delete(value.getId());
		Assertions.assertFalse(repository.existsById(value.getId()));
	}

	@Test
	void deleteNotMandatory() {
		final var id = repository.findBy("parameter.id", "service:id:ldap:quarantine-dn").getId();
		Assertions.assertTrue(repository.existsById(id));
		resource.delete(id);
		Assertions.assertFalse(repository.existsById(id));
	}

	/**
	 * Return the subscription identifier of MDA. Assumes there is only one subscription for a service.
	 */
	private int getSubscription(final String project) {
		return getSubscription(project, BugTrackerResource.SERVICE_KEY);
	}

	@Test
	void checkOwnershipDisjunction() {
		final var node = new Node();
		node.setId("service:id");
		final var parameter = new Parameter();
		parameter.setOwner(node);
		final var node2 = new Node();
		node2.setId("service:other");
		final var node3 = new Node();
		node3.setId("service:other:sub");
		node3.setRefined(node2);
		Assertions.assertThrows(BusinessException.class, () -> resource.checkOwnership(parameter, node3));
	}

	@Test
	void checkOwnership() {
		final var node = new Node();
		node.setId("service:id");
		final var parameter = new Parameter();
		parameter.setOwner(node);
		final var node2 = new Node();
		node2.setId("service:id:sub");
		node2.setRefined(node);
		resource.checkOwnership(parameter, node2);
	}

	/* ------- availability flags: availableForSubscription / availableForNode ------- */

	/**
	 * {@code availableForSubscription=false} on a parameter must reject a subscription-level
	 * create. The validation runs before any persistence touches the {@link Subscription},
	 * so passing {@code null} for the subscription is enough to prove the early-bail path.
	 */
	@Test
	void createSubscriptionRejectsUnavailableForSubscription() {
		final var parameter = parameterRepository.findOneExpected(JiraBaseResource.PARAMETER_PROJECT);
		parameter.setAvailableForSubscription(Boolean.FALSE);
		parameterRepository.saveAndFlush(parameter);

		final var vo = new ParameterValueCreateVo();
		vo.setParameter(parameter.getId());
		vo.setInteger(10074);
		var list = List.of(vo);
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(list, (Subscription) null));
	}

	/**
	 * {@code availableForNode=false} on a parameter must reject a node-level create.
	 */
	@Test
	void createNodeRejectsUnavailableForNode() {
		final var parameter = parameterRepository.findOneExpected(JiraBaseResource.PARAMETER_PROJECT);
		parameter.setAvailableForNode(Boolean.FALSE);
		parameterRepository.saveAndFlush(parameter);

		final var vo = new ParameterValueCreateVo();
		vo.setParameter(parameter.getId());
		vo.setInteger(10074);
		var list = List.of(vo);

		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(list, (Node) null));
	}

	/**
	 * {@code availableForNode=false} on a parameter must reject node updates that touch it.
	 */
	@Test
	void updateNodeRejectsUnavailableForNode() {
		final var parameter = parameterRepository.findOneExpected(JiraBaseResource.PARAMETER_PROJECT);
		parameter.setAvailableForNode(Boolean.FALSE);
		parameterRepository.saveAndFlush(parameter);

		final var vo = new ParameterValueCreateVo();
		vo.setParameter(parameter.getId());
		vo.setInteger(10074);
		var list = List.of(vo);

		Assertions.assertThrows(ValidationJsonException.class, () -> resource.update(list, null));
	}

	/**
	 * An {@code untouched=true} value re-uses the existing entity, so it bypasses the
	 * availability check — needed for "no-op update" flows that don't intend to change the
	 * value but still serialize it through the wizard's payload.
	 */
	@Test
	void updateNodeSkipsCheckForUntouchedValue() {
		final var parameter = parameterRepository.findOneExpected(JiraBaseResource.PARAMETER_PROJECT);
		parameter.setAvailableForNode(Boolean.FALSE);
		parameterRepository.saveAndFlush(parameter);

		final var vo = new ParameterValueCreateVo();
		vo.setParameter(parameter.getId());
		vo.setUntouched(true);

		// Call against an empty target node — the availability check is skipped, then
		// `saveOrUpdate` finds no existing value and throws BusinessException ("untouched
		// value must exist") which proves we reached past the availability gate.
		final var node = new Node();
		node.setId("service:bt:jira:availability-test");
		node.setName("availability-test");
		node.setRefined(em.find(Node.class, "service:bt:jira"));
		em.persist(node);
		em.flush();
		em.clear();
		var list = List.of(vo);
		var nodeEntity = em.find(Node.class, "service:bt:jira:availability-test");

		Assertions.assertThrows(BusinessException.class, () -> resource.update(list, nodeEntity));
	}

	/**
	 * Parameters flagged {@code availableForNode=false} must be filtered out of the
	 * node-parameter-value listing — the wizard's edit-node form uses this list and
	 * showing a parameter the backend won't accept would mislead the user.
	 */
	@Test
	void getNodeParametersFiltersUnavailableForNode() {
		final var hidden = parameterRepository.findOneExpected("service:bt:jira:user");
		hidden.setAvailableForNode(Boolean.FALSE);
		parameterRepository.saveAndFlush(hidden);

		final var parameters = resource.getNodeParameters("service:bt:jira:7", SubscriptionMode.LINK);
		Assertions.assertTrue(parameters.stream()
				.map(p -> p.getParameter().getId())
				.noneMatch("service:bt:jira:user"::equals));
	}

	@Test
	void updateListUntouchedNotExist() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setUntouched(true);
		parameterValue.setParameter("any");
		final List<ParameterValueCreateVo> values = Collections.singletonList(parameterValue);
		final var node = new Node();
		node.setId("service:id:ldap");
		Assertions.assertThrows(BusinessException.class, () -> resource.update(values, node));
	}

	@Test
	void getNodeParametersSecuredNotAdmin() {
		// The decrypted values are only for administrators, checked in code too
		initSpringSecurityContext("any");
		Assertions.assertThrows(AccessDeniedException.class,
				() -> resource.getNodeParametersSecured("service:bt:jira:6", SubscriptionMode.LINK));
	}

	@Test
	void updateNodeEvictsInheritedValues() {
		// The cached parameters of the child nodes and of the subscriptions include the values of this node
		cacheManager.getCache("node-parameters").put("service:bt:jira:6", "stale");
		cacheManager.getCache("subscription-parameters").put(1, "stale");
		resource.update(new ArrayList<>(), em.find(Node.class, "service:bt:jira"));
		Assertions.assertNull(cacheManager.getCache("node-parameters").get("service:bt:jira:6"));
		Assertions.assertNull(cacheManager.getCache("subscription-parameters").get(1));
	}

	@Test
	void updateNodeKeepsParentValues() {
		// A value of the parent node, inherited by all its instances
		final var parent = em.find(Node.class, "service:bt:jira");
		final var inherited = new ParameterValue();
		inherited.setNode(parent);
		inherited.setParameter(em.find(Parameter.class, "service:bt:jira:jdbc-driver"));
		inherited.setData("shared-driver");
		em.persist(inherited);
		em.flush();

		// Updating an instance without any value only deletes the values of this instance
		resource.update(new ArrayList<>(), em.find(Node.class, "service:bt:jira:6"));
		em.flush();
		em.clear();
		final var kept = em.find(ParameterValue.class, inherited.getId());
		Assertions.assertNotNull(kept);
		Assertions.assertEquals("service:bt:jira", kept.getNode().getId());
	}

	@Test
	void updateListUntouchedExists() {
		final var parameterValue = new ParameterValueCreateVo();
		parameterValue.setUntouched(true);
		parameterValue.setParameter("service:id:ldap:quarantine-dn");
		final List<ParameterValueCreateVo> values = Collections.singletonList(parameterValue);
		final var node = new Node();
		node.setId("service:id:ldap:dig");
		resource.update(values, node);
	}

	@Test
	void findAll() {
		final int projectId = projectRepository.findByName("MDA").getId();
		final List<ParameterValueVo> parameterValues = new ArrayList<>(
				resource.findAll(projectId, "service:bt:jira:pkey", "service:bt:jira:4", "MD"));
		Assertions.assertEquals(1, parameterValues.size());

		final var pValue = parameterValues.getFirst();
		Assertions.assertEquals("MDA", pValue.getText());

	}

	private ParameterValueCreateVo value(final String parameter, final String text) {
		final var value = new ParameterValueCreateVo();
		value.setParameter(parameter);
		value.setText(text);
		return value;
	}

	private ParameterValueCreateVo untouched(final String parameter) {
		final var value = new ParameterValueCreateVo();
		value.setParameter(parameter);
		value.setUntouched(true);
		return value;
	}

	@Test
	void toCheckParametersEdit() {
		// The stored secured user is kept, the URL is the new one, the stored values no longer sent are dropped
		final var parameters = resource.toCheckParameters("service:bt:jira:6",
				List.of(untouched("service:bt:jira:user"), value("service:bt:jira:url", "http://remote")));
		Assertions.assertEquals(Map.of("service:bt:jira:user", "junit", "service:bt:jira:url", "http://remote"), parameters);
	}

	@Test
	void toCheckParametersInherited() {
		// The values of the parent nodes apply to a new node, like on a saved node
		final var inherited = new ParameterValue();
		inherited.setNode(em.find(Node.class, "service:bt:jira"));
		inherited.setParameter(em.find(Parameter.class, "service:bt:jira:pkey"));
		inherited.setData("INHERITED");
		em.persist(inherited);
		em.flush();
		final var count = repository.count();

		final var parameters = resource.toCheckParameters("service:bt:jira:new",
				List.of(value("service:bt:jira:url", "http://new")));
		Assertions.assertEquals(Map.of("service:bt:jira:pkey", "INHERITED", "service:bt:jira:url", "http://new"), parameters);
		Assertions.assertEquals(count, repository.count());
	}

	@Test
	void toCheckParametersBlank() {
		// A blank value is not stored by a save: it is not part of the checked parameters
		Assertions.assertEquals(Map.of(), resource.toCheckParameters("service:bt:jira:new",
				List.of(value("service:bt:jira:url", "  "))));
	}

	@Test
	void toCheckParametersUntouchedWithoutValue() {
		// The project key has no stored value on this node
		final var values = List.of(untouched("service:bt:jira:pkey"));
		Assertions.assertThrows(BusinessException.class, () -> resource.toCheckParameters("service:bt:jira:6", values));
	}

	@Test
	void toCheckParametersPattern() {
		final var values = List.of(value("c_17", "A"));
		final var e = Assertions.assertThrows(ValidationJsonException.class,
				() -> resource.toCheckParameters("service:bt:jira:6", values));
		Assertions.assertEquals("Pattern", e.getErrors().get("c_17").getFirst().get("rule"));
	}

	// External values

	private static final String PASSWORD = "service:bt:jira:password";
	private static final String JIRA_SECRET = "secret/data/ligoj/" + PASSWORD;

	private ParameterValueCreateVo external(final String parameter, final String reference) {
		final var vo = value(parameter, reference);
		vo.setExternal(ParameterValue.EXTERNAL_MASTER);
		return vo;
	}

	private Node jira6() {
		return em.find(Node.class, "service:bt:jira:6");
	}

	private ParameterValue getStored(final String node, final String parameter) {
		em.flush();
		em.clear();
		return repository.getParameterValues(node).stream()
				.filter(v -> v.getParameter().getId().equals(parameter) && node.equals(v.getNode().getId())).findFirst()
				.orElse(null);
	}

	private void assertExternalRule(final ParameterValueCreateVo vo, final String rule) {
		final var list = List.of(vo);
		final var node = jira6();
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class, () -> resource.update(list, node)),
				vo.getParameter(), rule);
	}

	@Test
	void createExternal() {
		ExternalSecretResolverTest.mockStore(resolver);
		resource.update(List.of(external(PASSWORD, JIRA_SECRET + "#pwd")), jira6());
		final var entity = getStored("service:bt:jira:6", PASSWORD);
		Assertions.assertEquals(JIRA_SECRET + "#pwd", entity.getData());
		Assertions.assertEquals("master", entity.getExternal());
	}

	@Test
	void createExternalNode() {
		ExternalSecretResolverTest.mockStore(resolver);
		final var node = new Node();
		node.setId("service:bt:jira:8");
		node.setName("Jira 8");
		node.setRefined(em.find(Node.class, "service:bt:jira"));
		em.persist(node);
		resource.create(List.of(external(PASSWORD, JIRA_SECRET)), node);
		final var entity = getStored("service:bt:jira:8", PASSWORD);
		Assertions.assertEquals(JIRA_SECRET, entity.getData());
		Assertions.assertEquals("master", entity.getExternal());
	}

	@Test
	void createExternalSubscription() {
		ExternalSecretResolverTest.mockStore(resolver);
		final var subscription = em.createQuery("FROM Subscription WHERE node.id = 'service:bt:jira:6'", Subscription.class)
				.getResultList().getFirst();
		final var vo = external(PASSWORD, "secret/data/ligoj/service:build:jenkins");
		final var list = List.of(vo);
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class,
				() -> resource.create(list, subscription)), PASSWORD, "external-scope");
		resource.create(List.of(external(PASSWORD, JIRA_SECRET + "/" + subscription.getId())), subscription);
		em.flush();
		em.clear();
		final var entity = repository.findAllBy("subscription.id", subscription.getId()).stream()
				.filter(v -> v.getParameter().getId().equals(PASSWORD)).findFirst().orElseThrow();
		Assertions.assertEquals("master", entity.getExternal());
	}

	@Test
	void createExternalSource() {
		ExternalSecretResolverTest.mockStore(resolver);
		final var vo = external(PASSWORD, JIRA_SECRET);
		vo.setExternal("other");
		assertExternalRule(vo, "external-source");
	}

	@Test
	void createExternalType() {
		ExternalSecretResolverTest.mockStore(resolver);
		assertExternalRule(external("service:bt:jira:project", JIRA_SECRET), "external-type");
	}

	@Test
	void createExternalRefused() {
		ExternalSecretResolverTest.mockStore(resolver);
		parameterRepository.findOneExpected(PASSWORD).setAvailableForExternal(false);
		assertExternalRule(external(PASSWORD, JIRA_SECRET), "not-available-for-external");
	}

	@Test
	void createExternalNotConfigured() {
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn(false).when(store).isEnabled();
		assertExternalRule(external(PASSWORD, JIRA_SECRET), "external-not-configured");
	}

	@Test
	void createExternalScope() {
		ExternalSecretResolverTest.mockStore(resolver);
		assertExternalRule(external(PASSWORD, "secret/data/ligoj/service:build:jenkins"), "external-scope");
	}

	@Test
	void createExternalIgnoresPattern() {
		ExternalSecretResolverTest.mockStore(resolver);
		resource.update(List.of(external("c_17", "secret/data/ligoj/c_17#c")), jira6());
		Assertions.assertEquals("secret/data/ligoj/c_17#c", getStored("service:bt:jira:6", "c_17").getData());
	}

	@Test
	void updateUntouchedExternal() {
		ExternalSecretResolverTest.mockStore(resolver);
		resource.update(List.of(external(PASSWORD, JIRA_SECRET)), jira6());
		final var untouched = value(PASSWORD, null);
		untouched.setUntouched(true);
		resource.update(List.of(untouched), jira6());
		final var entity = getStored("service:bt:jira:6", PASSWORD);
		Assertions.assertEquals(JIRA_SECRET, entity.getData());
		Assertions.assertEquals("master", entity.getExternal());
	}

	@Test
	void updateExternalToStored() {
		ExternalSecretResolverTest.mockStore(resolver);
		resource.update(List.of(external(PASSWORD, JIRA_SECRET)), jira6());
		resource.update(List.of(value(PASSWORD, "stored")), jira6());
		final var entity = getStored("service:bt:jira:6", PASSWORD);
		Assertions.assertNull(entity.getExternal());
		Assertions.assertEquals("stored", encryptor.decrypt(entity.getData()));
	}

	@Test
	void getNodeParametersExternal() {
		ExternalSecretResolverTest.mockStore(resolver);
		resource.update(List.of(external(PASSWORD, JIRA_SECRET)), jira6());
		// An encrypted reference is shown decrypted
		final var stored = getStored("service:bt:jira:6", PASSWORD);
		stored.setData(encryptor.encrypt(JIRA_SECRET));
		em.merge(stored);
		em.flush();
		for (final var values : List.of(resource.getNodeParameters("service:bt:jira:6", SubscriptionMode.LINK),
				resource.getNodeParametersSecured("service:bt:jira:6", SubscriptionMode.LINK))) {
			final var vo = values.stream().filter(v -> v.getParameter().getId().equals(PASSWORD)).findFirst().orElseThrow();
			Assertions.assertEquals(JIRA_SECRET, vo.getText());
			Assertions.assertEquals("master", vo.getExternal());
			Assertions.assertEquals(JIRA_SECRET, vo.getParameter().getExternalPrefix());
		}
	}

	// Resolution of external values

	/**
	 * Store an external value of a node, replacing the existing one.
	 */
	private ParameterValue setExternal(final String node, final String parameter, final String data) {
		final var value = repository.getParameterValues(node).stream()
				.filter(v -> node.equals(v.getNode().getId()) && v.getParameter().getId().equals(parameter)).findFirst()
				.orElseGet(() -> {
					final var created = new ParameterValue();
					created.setNode(em.find(Node.class, node));
					created.setParameter(em.find(Parameter.class, parameter));
					return created;
				});
		value.setData(data);
		value.setExternal(ParameterValue.EXTERNAL_MASTER);
		return repository.saveAndFlush(value);
	}

	private int jira6Subscription() {
		return em.createQuery("SELECT id FROM Subscription WHERE node.id = 'service:bt:jira:6'", Integer.class)
				.getResultList().getFirst();
	}

	@SuppressWarnings("unchecked")
	private Map<String, ParameterData> getCached(final String cache, final Object key) {
		return (Map<String, ParameterData>) cacheManager.getCache(cache).get(key).get();
	}

	@Test
	void getSubscriptionParametersExternal() {
		clearAllCache();
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn("resolved").when(store).read(JIRA_SECRET, "password");
		setExternal("service:bt:jira:6", PASSWORD, JIRA_SECRET + "#password");
		final var subscription = jira6Subscription();
		final var parameters = resource.getSubscriptionParameters(subscription);
		Assertions.assertEquals("resolved", parameters.get(PASSWORD));
		Assertions.assertEquals("http://localhost:8120", parameters.get("service:bt:jira:url"));
		Assertions.assertEquals(new ParameterData(JIRA_SECRET + "#password", "master", "service:bt:jira:6"),
				getCached("subscription-parameters", subscription).get(PASSWORD));
		Assertions.assertEquals(new ParameterData("http://localhost:8120", null, null),
				getCached("subscription-parameters", subscription).get("service:bt:jira:url"));
	}

	@Test
	void getNodeParametersExternalResolved() {
		clearAllCache();
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn("resolved").when(store).read(JIRA_SECRET, "password");
		setExternal("service:bt:jira:6", PASSWORD, JIRA_SECRET);
		Assertions.assertEquals("resolved", resource.getNodeParameters("service:bt:jira:6").get(PASSWORD));
		Assertions.assertEquals(new ParameterData(JIRA_SECRET, "master", "service:bt:jira:6"),
				getCached("node-parameters", "service:bt:jira:6").get(PASSWORD));
	}

	@Test
	void getParametersInheritedContext() {
		clearAllCache();
		// Valid for the holding node "service:bt", not for the instance "service:bt:jira:6"
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn("inherited").when(store).read("secret/data/ligoj/c_17", "c");
		setExternal("service:bt", "c_17", "secret/data/ligoj/c_17#c");
		Assertions.assertEquals("inherited", resource.getNodeParameters("service:bt:jira:6").get("c_17"));
		Assertions.assertEquals("inherited", resource.getSubscriptionParameters(jira6Subscription()).get("c_17"));
		Assertions.assertEquals("service:bt", getCached("node-parameters", "service:bt:jira:6").get("c_17").context());
	}

	@Test
	void encryptedReference() {
		clearAllCache();
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn("resolved").when(store).read(JIRA_SECRET, "password");
		setExternal("service:bt:jira:6", PASSWORD, encryptor.encrypt(JIRA_SECRET));
		Assertions.assertEquals("resolved", resource.getNodeParameters("service:bt:jira:6").get(PASSWORD));
		Assertions.assertEquals("resolved", resource.toValue(setExternal("service:bt:jira:6", PASSWORD, encryptor.encrypt(JIRA_SECRET))));
	}

	@Test
	void toValue() {
		final var value = setExternal("service:bt:jira:6", PASSWORD, "  ");
		value.setExternal(null);
		Assertions.assertNull(resource.toValue(value));
		value.setData(encryptor.encrypt("plain"));
		Assertions.assertEquals("plain", resource.toValue(value));
	}

	@Test
	void getNodeParametersExternalFailure() {
		clearAllCache();
		ExternalSecretResolverTest.mockStore(resolver);
		setExternal("service:bt:jira:6", PASSWORD, "secret/data/ligoj/service:build:jenkins");
		final var e = Assertions.assertThrows(BusinessException.class, () -> resource.getNodeParameters("service:bt:jira:6"));
		Assertions.assertEquals("external-scope", e.getMessage());
		// The stored data is still cached
		Assertions.assertNotNull(getCached("node-parameters", "service:bt:jira:6"));
	}

	@Test
	void toCheckParametersExternal() {
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		Mockito.doReturn("form").when(store).read(JIRA_SECRET + "/form", "password");
		Mockito.doReturn("stored").when(store).read(JIRA_SECRET, "password");
		Mockito.doReturn("inherited").when(store).read("secret/data/ligoj/c_17", "c");
		setExternal("service:bt", "c_17", "secret/data/ligoj/c_17#c");

		// Form reference
		var result = resource.toCheckParameters("service:bt:jira:6", List.of(external(PASSWORD, JIRA_SECRET + "/form")));
		Assertions.assertEquals("form", result.get(PASSWORD));
		Assertions.assertEquals("inherited", result.get("c_17"));

		// Stored reference, untouched
		setExternal("service:bt:jira:6", PASSWORD, JIRA_SECRET);
		final var untouched = value(PASSWORD, null);
		untouched.setUntouched(true);
		result = resource.toCheckParameters("service:bt:jira:6", List.of(untouched));
		Assertions.assertEquals("stored", result.get(PASSWORD));

		// Out of scope form reference
		final var list = List.of(external(PASSWORD, "secret/data/ligoj/service:build:jenkins"));
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class,
				() -> resource.toCheckParameters("service:bt:jira:6", list)), PASSWORD, "external-scope");
	}

	@Test
	void viewersNeverSeeExternal() {
		final var url = "service:bt:jira:url";
		final var external = setExternal("service:bt:jira:6", url, JIRA_SECRET + "#url");
		final var subscription = jira6Subscription();
		final var subscriptionValue = repository.findAllBy("subscription.id", subscription).getFirst();
		subscriptionValue.setExternal(ParameterValue.EXTERNAL_MASTER);
		repository.saveAndFlush(subscriptionValue);
		final var hidden = List.of(external.getId(), subscriptionValue.getId());

		Assertions.assertFalse(resource.getNonSecuredSubscriptionParameters(subscription).containsKey(url));
		Assertions.assertFalse(resource.getNonSecuredSubscriptionParameters(subscription)
				.containsKey(subscriptionValue.getParameter().getId()));
		final var project = em.find(Subscription.class, subscription).getProject().getId();
		Assertions.assertTrue(subscriptionRepository.findAllWithValuesSecureByProject(project).stream()
				.noneMatch(r -> hidden.contains(((ParameterValue) r[1]).getId())));
		Assertions.assertTrue(subscriptionRepository.findAllWithValuesSecureByNode("service:bt:jira:6").stream()
				.noneMatch(r -> hidden.contains(((ParameterValue) r[1]).getId())));
		Assertions.assertTrue(nodeRepository.findAllWithValuesSecure().stream()
				.noneMatch(r -> r[1] != null && hidden.contains(((ParameterValue) r[1]).getId())));
		Assertions.assertTrue(resource.findAll(project, subscriptionValue.getParameter().getId(), "service:bt:jira:6",
				subscriptionValue.getData()).isEmpty());
	}
}
