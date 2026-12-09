package com.nocteon.nocteon_api.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.nocteon.nocteon_api.common.dto.ApiResponse;

/**
 * One handler, six database refusals, six sentences.
 *
 * <p>The old handler answered "Duplicate entry" for anything that was not a
 * slug or a foreign key, so a CHECK constraint and a missing NOT NULL looked
 * like a duplicated name to the operator.
 */
class DataIntegrityViolationMappingTest {

    private final GlobalExceptionHandler handler;

    DataIntegrityViolationMappingTest() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        this.handler = new GlobalExceptionHandler(source);
    }

    private ResponseEntity<ApiResponse<Void>> map(String sqlMessage) {
        return handler.handleDataIntegrityViolation(new DataIntegrityViolationException(
                "could not execute statement", new SQLException(sqlMessage)));
    }

    private String messageOf(String sqlMessage) {
        ResponseEntity<ApiResponse<Void>> response = map(sqlMessage);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        return response.getBody().getMessage();
    }

    @Test
    void aForeignKeyRefusalSaysTheRowIsStillReferenced() {
        assertThat(messageOf(
                "update or delete on table \"categories\" violates foreign key constraint "
                        + "\"products_category_id_fkey\" on table \"products\""))
                .isEqualTo("Cannot delete — this item is still used elsewhere");
    }

    @Test
    void anEmailUniqueViolationNamesTheEmail() {
        assertThat(messageOf(
                "duplicate key value violates unique constraint \"users_email_key\""))
                .isEqualTo("An account with this email already exists");
    }

    @Test
    void aUsernameUniqueViolationNamesTheUsername() {
        assertThat(messageOf(
                "duplicate key value violates unique constraint \"users_username_key\""))
                .isEqualTo("An account with this username already exists");
    }

    @Test
    void anOrderNumberUniqueViolationNamesTheOrderNumber() {
        assertThat(messageOf(
                "duplicate key value violates unique constraint \"idx_orders_order_number\""))
                .isEqualTo("An order with this number already exists");
    }

    @Test
    void aCheckViolationIsNotADuplicate() {
        assertThat(messageOf(
                "new row for relation \"product_variants\" violates check constraint "
                        + "\"chk_product_variants_stock_quantity_non_negative\""))
                .isEqualTo("The data violates a database rule");
    }

    @Test
    void aNotNullViolationIsNotADuplicate() {
        assertThat(messageOf(
                "null value in column \"provider\" of relation \"users\" violates not-null constraint"))
                .isEqualTo("A required value is missing");
    }

    @Test
    void anUnrecognisedIntegrityFailureIsAConflictNotADuplicate() {
        assertThat(messageOf("some integrity failure with no recognisable constraint"))
                .isEqualTo("This change conflicts with the current state — refresh and try again");
    }

    @Test
    void aNewsletterEmailUniqueViolationIsAGenericDuplicateNotAnAccountEmail() {
        assertThat(messageOf(
                "duplicate key value violates unique constraint \"newsletter_subscribers_email_key\""))
                .isEqualTo("Duplicate entry — this item already exists");
    }

    @Test
    void aPromoCategoryPrimaryKeyIsNotAPromoCodeDuplicate() {
        assertThat(messageOf(
                "duplicate key value violates unique constraint \"promo_code_categories_pkey\""))
                .isEqualTo("Duplicate entry — this item already exists");
    }
}
