package com.kiwi.server.service;

import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.model.KeyBundle;


public final class KeyServiceImpl implements KeyService {
    private static final String BUNDLE_NOT_FOUND = "Key bundle not found";

    private final KeyBundleDao keyBundleDao;

    public KeyServiceImpl(KeyBundleDao keyBundleDao) {
        this.keyBundleDao = keyBundleDao;
    }

    @Override
    public KeyBundle upload(long userId, String encryptionPublicKey,
                            String identitySigningPublicKey) {
        KeyValidator.requireValid(encryptionPublicKey, identitySigningPublicKey);

        KeyBundle bundle = new KeyBundle();
        bundle.setUserId(userId);
        bundle.setEncryptionPublicKey(encryptionPublicKey);
        bundle.setIdentitySigningPublicKey(identitySigningPublicKey);
        return keyBundleDao.upsert(bundle);
    }

    @Override
    public KeyBundle get(long targetUserId) {
        return keyBundleDao.findByUserId(targetUserId)
                .orElseThrow(() -> new NotFoundException(BUNDLE_NOT_FOUND));
    }
}
