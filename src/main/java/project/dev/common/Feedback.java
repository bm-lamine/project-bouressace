package project.dev.common;

public enum Feedback {
    POSITIVE,
    NEGATIVE,
    NEUTRAL;

    public String display() {
        switch (this) {
            case POSITIVE:
                return "Positive";
            case NEGATIVE:
                return "Negative";
            default:
                return "Neutral";
        }
    }
}
