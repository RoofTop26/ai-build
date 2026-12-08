package com.example.usermanagement.admin;

import com.example.usermanagement.auth.AccountDirectory;
import com.example.usermanagement.auth.AccountRealm;
import com.example.usermanagement.auth.AuthAccount;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Admins (legacy {@code admins} table) for the auth services. */
@Component
public class AdminAccountDirectory implements AccountDirectory {

    private final AdminRepository admins;

    public AdminAccountDirectory(AdminRepository admins) {
        this.admins = admins;
    }

    @Override
    public AccountRealm realm() {
        return AccountRealm.ADMIN;
    }

    @Override
    public Optional<AuthAccount> findByNormalizedUsername(String username) {
        return admins.findByNormalizedUsername(username).map(AdminAccountDirectory::toAccount);
    }

    @Override
    public Optional<AuthAccount> findById(long id) {
        return admins.findById(id).map(AdminAccountDirectory::toAccount);
    }

    static AuthAccount toAccount(Admin admin) {
        return new AuthAccount(admin.getId(), admin.getUsername(), null, admin.getPassword(), admin.isActive());
    }
}
