package project.dev.common;


/**
 * Clear, user-displayable validation / business error. All validation is done
 * on the server side; the message is meant to be shown to the user as-is.
 */
public class OrderException extends Exception {

    private static final long serialVersionUID = 1L;

    public OrderException(String message) {
        super(message);
    }
}
