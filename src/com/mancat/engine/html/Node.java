package com.mancat.engine.html;

public abstract class Node {
    Element parent;

    public Element parent() {
        return parent;
    }

    public abstract String text();
}
