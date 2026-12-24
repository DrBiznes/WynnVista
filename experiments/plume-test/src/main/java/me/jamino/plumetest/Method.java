package me.jamino.plumetest;

/** The ways of drawing the plume that are compared. */
public enum Method {
    OFF("off", 0),
    TODAY("today's method", 0),
    PICTURE_512("saved picture, 512 px", 512),
    PICTURE_1024("saved picture, 1024 px", 1024);

    private final String label;
    private final int pictureSize;

    Method(String label, int pictureSize) {
        this.label = label;
        this.pictureSize = pictureSize;
    }

    public String label() { return label; }
    /** Side of the saved picture, 0 for a method without one. */
    public int pictureSize() { return pictureSize; }
}
