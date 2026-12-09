/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import org.ligoj.bootstrap.core.resource.BusinessException;
import org.ligoj.bootstrap.core.validation.ValidationJsonException;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * A parameter value read from a secret manager that cannot be resolved. Its parameters are the parameter identifier,
 * then the cause when known.
 */
public class ExternalValueException extends BusinessException {

	/**
	 * SID
	 */
	private static final long serialVersionUID = 1L;

	/**
	 * The parameter identifier.
	 */
	private final String parameter;

	/**
	 * The cause, <code>null</code> when the value was not read.
	 */
	private final String reason;

	/**
	 * Constructor of a value that was not read.
	 *
	 * @param message   The error code.
	 * @param parameter The parameter identifier.
	 */
	public ExternalValueException(final String message, final String parameter) {
		super(message, parameter);
		this.parameter = parameter;
		this.reason = null;
	}

	/**
	 * Constructor of a value that cannot be read.
	 *
	 * @param message   The error code.
	 * @param parameter The parameter identifier.
	 * @param reason    The cause, without any secret.
	 */
	public ExternalValueException(final String message, final String parameter, final String reason) {
		super(message, parameter, reason);
		this.parameter = parameter;
		this.reason = reason;
	}

	/**
	 * Return this failure as the validation error of its parameter, the cause as the rule parameter
	 * <code>cause</code>.
	 *
	 * @return The validation errors, keyed by the parameter identifier.
	 */
	public Map<String, List<Map<String, Serializable>>> getErrors() {
		final var errors = reason == null ? new ValidationJsonException(parameter, getMessage())
				: new ValidationJsonException(parameter, getMessage(), "cause", reason);
		return errors.getErrors();
	}
}
