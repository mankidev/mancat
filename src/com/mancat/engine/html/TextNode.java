package com.mancat.engine.html;

public final class TextNode extends Node {
    private final String text;

    public TextNode(String text) {
        this.text = text;
    }

    @Override
    public String text() {
        return text;
    }
}
