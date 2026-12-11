package cn.lineai.ui.tokens;

/**
 * A view tree that can restyle itself in place when the palette changes.
 *
 * <p>{@link cn.lineai.ui.kit.SettingsPage} implements this by delegating to its
 * {@link ThemeBinder}; pages that do not extend it but still own a binder can opt in so the screen
 * host stops special-casing one concrete type. Applying tokens must never rebuild children that
 * the user is interacting with.</p>
 */
public interface TokenAware {

    /**
     * Restyles the view tree for a new palette snapshot.
     *
     * @param tokens replacement palette; never null
     */
    void applyTokens(Tokens tokens);
}
