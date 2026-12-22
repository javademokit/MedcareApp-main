package com.medora.kafka.medoraAI.bill;

import org.springframework.http.HttpStatus;

/** A bill could not be read; the message is shown to the user. */
public class BillExtractionException extends RuntimeException {
	private final HttpStatus status;

	public BillExtractionException(HttpStatus status, String message) {
		super(message);
		this.status = status;
	}

	public HttpStatus getStatus() {
		return status;
	}
}
