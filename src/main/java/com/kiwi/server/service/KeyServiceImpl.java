package com.kiwi.server.service;

import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.model.KeyBundle;

import java.util.Objects;

public final class KeyServiceImpl implements KeyService {
    private static final String BUNDLE_NOT_FOUND = "Key bundle not found";

    private final KeyBundleDao keyBundleDao;

    public KeyServiceImpl(KeyBundleDao keyBundleDao) {
        this.keyBundleDao = Objects.requireNonNull(keyBundleDao, "keyBundleDao");
    }

    @Override
    public KeyBundle upload(long userId, String identityKey, String signedPreKey,
                            String preKeySignature) {
        KeyValidator.requireValid(identityKey, signedPreKey, preKeySignature);

        KeyBundle bundle = new KeyBundle();
        bundle.setUserId(userId);
        bundle.setIdentityKey(identityKey);
        bundle.setSignedPreKey(signedPreKey);
        bundle.setPreKeySignature(preKeySignature);
        return keyBundleDao.upsert(bundle);
    }

    @Override
    public KeyBundle get(long targetUserId) {
        return keyBundleDao.findByUserId(targetUserId)
                .orElseThrow(() -> new NotFoundException(BUNDLE_NOT_FOUND));
    }
}
