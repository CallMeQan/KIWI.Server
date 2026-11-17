package com.kiwi.server.model;

import com.kiwi.server.exception.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The two enums keep the exact text the API and the database already use. No database needed. */
class EnumsTest {

    @Test
    void messageTypeNamesAreTheWireAndDatabaseText() {
        assertEquals("TEXT", MessageType.TEXT.name());
        assertEquals("FILE_KEY", MessageType.FILE_KEY.name());
        assertEquals("SENDER_KEY", MessageType.SENDER_KEY.name());
        assertEquals(3, MessageType.values().length);
    }

    @Test
    void fromWireAcceptsExactlyTheThreeKinds() {
        for (MessageType type : MessageType.values()) {
            assertEquals(type, MessageType.fromWire(type.name()));
        }
    }

    @Test
    void fromWireRejectsUnknownMissingAndWrongCaseText() {
        assertThrows(ValidationException.class, () -> MessageType.fromWire("SYSTEM"));
        assertThrows(ValidationException.class, () -> MessageType.fromWire("text"));
        assertThrows(ValidationException.class, () -> MessageType.fromWire(" TEXT"));
        assertThrows(ValidationException.class, () -> MessageType.fromWire(""));
        assertThrows(ValidationException.class, () -> MessageType.fromWire(null));
    }

    @Test
    void onlySenderKeyIsAddressedToOneRecipient() {
        assertTrue(MessageType.SENDER_KEY.isAddressedToOneRecipient());
        assertFalse(MessageType.TEXT.isAddressedToOneRecipient());
        assertFalse(MessageType.FILE_KEY.isAddressedToOneRecipient());
    }

    @Test
    void roleNamesMatchTheDatabaseConstraint() {
        assertEquals("OWNER", MemberRole.OWNER.name());
        assertEquals("MEMBER", MemberRole.MEMBER.name());
        assertEquals(MemberRole.OWNER, MemberRole.valueOf("OWNER"));
        assertEquals(MemberRole.MEMBER, MemberRole.valueOf("MEMBER"));
    }

    @Test
    void onlyTheOwnerManagesTheGroup() {
        assertTrue(MemberRole.OWNER.canManageGroup());
        assertFalse(MemberRole.MEMBER.canManageGroup());
        ConversationMember owner = new ConversationMember();
        owner.setRole(MemberRole.OWNER);
        ConversationMember member = new ConversationMember();
        member.setRole(MemberRole.MEMBER);
        assertTrue(owner.isOwner());
        assertFalse(member.isOwner());
    }
}
