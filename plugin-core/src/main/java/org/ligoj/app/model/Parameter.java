/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.validator.constraints.Length;
import org.ligoj.app.api.SubscriptionMode;
import org.ligoj.bootstrap.core.model.AbstractStringKeyEntity;

/**
 * Parameter definition.
 */
@Getter
@Setter
@Entity
@ToString(callSuper = true)
@Table(name = "LIGOJ_PARAMETER", indexes = @Index(name = "IX_PARAMETER_OWNER", columnList = "owner"))
public class Parameter extends AbstractStringKeyEntity {

	/**
	 * Type
	 */
	@NotNull
	@Enumerated(EnumType.STRING)
	@Column(length = 10)
	private ParameterType type = ParameterType.TEXT;

	/**
	 * Optional JSON constraint data. The value of this field can be read from different manners depending on the
	 * {@link #type} value :
	 * <ul>
	 * <li>Case of 'text' : contains an optional 'pattern' property to validate the text.</li>
	 * <li>Case of 'tags' : this constraint is useless, and can be null.</li>
	 * <li>Case of 'integer' : contains optional constraint 'min' and 'max' properties.</li>
	 * <li>Case of 'select' : this constraint is read as list of available values, single selection mode. Contains
	 * optional constraints 'min' and 'max' properties.</li>
	 * <li>Case of 'multiple' : this constraint is read as list of available values, multiple selection mode.</li>
	 * <li>Case of 'date' : this constraint is useless, and can be null.</li>
	 * <li>Case of 'binary' : this constraint is useless, and can be null.</li>
	 * </ul>
	 */
	@Length(max = 512)
	@Column(length = 512)
	private String data;

	/**
	 * <code>true</code> when this pa
	 */
	private boolean mandatory;

	/**
	 * Attached node consuming this parameter.
	 */
	@ManyToOne
	@NotNull
	@JoinColumn(name = "owner")
	private Node owner;

	/**
	 * Associated mode.
	 */
	@Enumerated(EnumType.STRING)
	@Column(length = 10)
	@NotNull
	private SubscriptionMode mode = SubscriptionMode.ALL;

	/**
	 * The optional default value of this parameter. May be <code>null</code>.
	 */
	private String defaultValue;

	/**
	 * <code>true</code> when this parameter is secured. A secured parameter is not available for read access and will
	 * be encrypted.
	 */
	private boolean secured;

	/**
	 * <code>true</code> when this parameter is available at subscription level. Otherwise, this parameter is hidden, and ignored for subscription.
	 * Default is <code>true</code>.
	 */
	private Boolean availableForSubscription;

	/**
	 * <code>true</code> when this parameter is available at node level. Otherwise, this parameter is hidden, and ignored for node configuration.
	 * Default is <code>true</code>.
	 */
	private Boolean availableForNode;

	/**
	 * <code>false</code> when a value of this parameter cannot be a reference to an external secret, such as a value
	 * read by a database query. Default is <code>true</code>.
	 */
	private Boolean availableForExternal;

	/**
	 * <code>true</code> when this parameter is deprecated: still read and editable, but superseded by another one. The
	 * UI marks it and shows the optional <code>&lt;id&gt;-deprecated</code> notice of the plugin. Nullable, so the
	 * schema update leaves existing rows untouched; <code>null</code> means not deprecated.
	 */
	private Boolean deprecated;

}
