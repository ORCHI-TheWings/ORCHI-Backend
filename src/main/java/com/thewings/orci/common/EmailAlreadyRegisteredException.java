package com.thewings.orci.common;

/** Thrown when signup uses an email that is already registered. */
public class EmailAlreadyRegisteredException extends RuntimeException {

  /** Creates the exception for the given email. */
  public EmailAlreadyRegisteredException(String email) {
    super(email + " is already registered");
  }
}
