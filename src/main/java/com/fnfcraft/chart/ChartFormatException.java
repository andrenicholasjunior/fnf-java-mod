package com.fnfcraft.chart;

/** The chart JSON is valid JSON, but it is not a usable FNF chart. */
public class ChartFormatException extends Exception {
    public ChartFormatException(String message) {
        super(message);
    }
}
