package com.shinianjava.application.requirement.change;

/** A proposed replacement of one existing requirement, never an implicit confirmation. */
public record RequirementChange(String key, String oldValue, String newValue, String sourceQuote) {}
