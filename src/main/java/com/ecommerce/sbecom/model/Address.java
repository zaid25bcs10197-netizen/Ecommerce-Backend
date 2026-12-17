package com.ecommerce.sbecom.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "addresses")
public class Address {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "address_id")
    private Long addressId;

    @NotBlank
    @Size(min = 5, message = "street name must contain atleast 5 character")
    private String street;

    @NotBlank
    @Size(min = 5, message = "building  name must contain atleast 5 character")
    private String buildingName;

    @NotBlank
    @Size(min = 4, message = "city  name must contain atleast 4 character")
    private String city;

    @NotBlank
    @Size(min = 2, message = "state  name must contain atleast 2 character")
    private String state;

    @NotBlank
    @Size(min = 2, message = "country  name must contain atleast 2 character")
    private String country;

    @NotBlank
    @Size(min = 6, message = "pincode must contain atleast 6 character")
    private String pincode;


    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;

    public void Addresses( String street, String buildingName, String city, String state, String country, String pincode) {
        this.street = street;
        this.buildingName = buildingName;
        this.city = city;
        this.state = state;
        this.country = country;
        this.pincode = pincode;
    }

}
