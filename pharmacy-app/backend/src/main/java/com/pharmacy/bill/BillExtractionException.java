package com.pharmacy.bill;

import com.pharmacy.common.ApiException;
import org.springframework.http.HttpStatus;

/** A bill could not be read; the message is shown to the user by the app's normal error handler. */
public class BillExtractionException extends ApiException {
	public BillExtractionException(HttpStatus status, String message) {
		super(status, message);
	}
}
