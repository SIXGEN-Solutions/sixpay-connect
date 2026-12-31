package com.sixpay.administration.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.sixpay.administration.domain.model.GeneralParameter;

@Entity
@Table(name = "general_parameter")
public class GeneralParameterJpaEntity {

    @Id
    @Column(name = "type_code", nullable = false, length = 64)
    private String typeCode;

    @Column(name = "valeur_code", nullable = false, length = 256)
    private String valeurCode;

    @Column(name = "description", length = 512)
    private String description;

    protected GeneralParameterJpaEntity() {
    }

    public GeneralParameterJpaEntity(GeneralParameter parameter) {
        this.typeCode = parameter.typeCode();
        this.valeurCode = parameter.valeurCode();
        this.description = parameter.description();
    }

    public void replace(GeneralParameter parameter) {
        this.valeurCode = parameter.valeurCode();
        this.description = parameter.description();
    }

    public GeneralParameter toDomain() {
        return new GeneralParameter(typeCode, valeurCode, description);
    }

    public String getTypeCode() {
        return typeCode;
    }

    public String getValeurCode() {
        return valeurCode;
    }

    public String getDescription() {
        return description;
    }
}
