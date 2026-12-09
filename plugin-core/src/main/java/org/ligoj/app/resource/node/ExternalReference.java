/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import java.io.Serializable;

/**
 * A checked reference to a field of an external secret.
 *
 * @param path  The normalized API path of the secret, without <code>/v1/</code>.
 * @param field The field of the secret.
 */
public record ExternalReference(String path, String field) implements Serializable {
}
