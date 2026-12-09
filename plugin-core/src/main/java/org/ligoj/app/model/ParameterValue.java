/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.Length;
import org.ligoj.app.api.NodeScoped;
import org.ligoj.bootstrap.core.model.AbstractAudited;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * Parameter value.
 */
@Getter
@Setter
@Entity
@Table(name = "LIGOJ_PARAMETER_VALUE", uniqueConstraints = { @UniqueConstraint(columnNames = { "parameter", "node" }),
		@UniqueConstraint(columnNames = { "parameter", "subscription" }) }, indexes = {
				@Index(name = "IX_PARAMETER_VALUE_SUBSCRIPTION", columnList = "subscription"),
				@Index(name = "IX_PARAMETER_VALUE_NODE", columnList = "node") })
@ToString(of = { "parameter", "data" })
public class ParameterValue extends AbstractAudited<Integer> implements NodeScoped<Integer> {

	/**
	 * {@link #external} source of a secret read through the connection of the master password.
	 */
	public static final String EXTERNAL_MASTER = "master";

	/**
	 * Parameter definition
	 */
	@NotNull
	@ManyToOne
	private Parameter parameter;

	/**
	 * JSON data can be read from different manners depending on the {@link #parameter} type value :
	 * <ul>
	 * <li>Case of 'text' : data is plain text.</li>
	 * <li>Case of 'tags' : data is the array of entered tags.</li>
	 * <li>Case of 'integer' : data is plain text to convert with {@link Integer#parseInt(String)}.</li>
	 * <li>Case of 'select' : data is index within the provided list of attached criteria.</li>
	 * <li>Case of 'multiple' : data is the array of indexes within the provided list of attached criteria.</li>
	 * <li>Case of 'date' : data is a UNIX timestamp.</li>
	 * <li>Case of 'binary' : data is plain text to convert to boolean with {@link Boolean#parseBoolean(String)}.</li>
	 * </ul>
	 */
	@Length(max = 4096)
	@Column(length = 4096)
	private String data;

	/**
	 * Source of an external value. <code>null</code> when {@link #data} is the value. {@value #EXTERNAL_MASTER} when
	 * {@link #data} is the reference of a secret read through the connection of the master password, as
	 * <code>path</code> or <code>path#field</code>.
	 */
	@Length(max = 32)
	@Column(length = 32)
	private String external;

	/**
	 * Optional linked node providing this value. Either this attribute, either {@link #subscription} is not
	 * <code>null</code>.
	 */
	@ManyToOne
	private Node node;

	/**
	 * Optional linked subscription providing this value. Either this attribute, either {@link #node} is not
	 * <code>null</code>.
	 */
	@ManyToOne
	private Subscription subscription;
}
