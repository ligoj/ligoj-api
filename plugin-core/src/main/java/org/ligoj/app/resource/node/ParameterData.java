/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import java.io.Serializable;

/**
 * A stored parameter value, as cached: never a resolved external secret.
 *
 * @param value    The decrypted and trimmed value, or the reference of an external value.
 * @param external The source of an external value, <code>null</code> for a value.
 * @param context  The node giving the scope of an external value: the node holding it, or the subscribed node.
 *                 <code>null</code> for a value.
 */
public record ParameterData(String value, String external, String context) implements Serializable {
}
