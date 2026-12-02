package cn.lineai.engine.prompt;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The chat system prompt is frozen: it carries no placeholders, no tool inventory and no session
 * state, so every request of a conversation sends byte-identical text.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SystemPromptAssemblerTest {

    private SystemPromptAssembler assembler() {
        PromptCatalog catalog = new AssetPromptCatalog(
                path -> RuntimeEnvironment.getApplication().getAssets().open(path));
        return new SystemPromptAssembler(new PromptStore(catalog, null));
    }

    @Test public void staticPromptHasNoPlaceholdersLeft() {
        String prompt = assembler().staticPrompt();
        assertFalse(prompt, prompt.contains("{{"));
        assertTrue(prompt, prompt.contains("You are LineCode"));
    }

    @Test public void staticPromptCarriesNoToolInventoryOrSessionState() {
        String prompt = assembler().staticPrompt();
        assertFalse(prompt, prompt.contains("## Available tools"));
        assertFalse(prompt, prompt.contains("Current Session Mode"));
        assertFalse(prompt, prompt.contains("TODO"));
        assertFalse(prompt, prompt.contains("Communication Tone: Chat Mode"));
    }

    @Test public void staticPromptIsStableAcrossCalls() {
        SystemPromptAssembler assembler = assembler();
        assertEquals(assembler.staticPrompt(), assembler.staticPrompt());
    }

    @Test public void minimalPromptIsItsOwnConstant() {
        SystemPromptAssembler assembler = assembler();
        assertFalse(assembler.minimalPrompt().isEmpty());
        assertFalse(assembler.minimalPrompt().contains("{{"));
    }

    @Test public void summaryIsWrappedByItsPrefix() {
        String wrapped = assembler().summary("the summary");
        assertTrue(wrapped, wrapped.contains("the summary"));
    }
}
