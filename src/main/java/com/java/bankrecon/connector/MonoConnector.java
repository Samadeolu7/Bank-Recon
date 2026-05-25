package com.java.bankrecon.connector;

/**
 * MonoConnector -- disabled.
 * The bank feed now uses an upload-based architecture. CSV files are uploaded
 * directly by branch managers and parsed by Django. The Mono API polling
 * pipeline is no longer used.
 */
public class MonoConnector {
    // Intentionally left inactive. Not a Spring @Component.
}
