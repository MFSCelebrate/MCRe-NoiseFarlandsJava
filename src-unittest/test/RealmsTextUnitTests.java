package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonParser;
import com.mojang.realmsclient.dto.RealmsText;
import org.junit.jupiter.api.Test;

class RealmsTextUnitTests {
    @Test
    void formatsEachTranslationArgumentSeparately() {
        var json = JsonParser.parseString("""
            {"translationKey":"chat.type.text","args":["Alex","Hello"]}
            """).getAsJsonObject();
        assertEquals("<Alex> Hello", RealmsText.parse(json).createComponent().getString());
    }
}
