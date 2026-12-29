package org.example.loan.product;

import org.example.loan.model.ProductType;

/** The only place that maps a product type to its rules. */
public final class Products {

    private Products() {
    }

    public static LoanProduct forType(ProductType type) {
        return switch (type) {
            case PERSONAL:
                yield new PersonalLoan();
            case AUTO:
                yield new AutoLoan();
        };
    }
}
