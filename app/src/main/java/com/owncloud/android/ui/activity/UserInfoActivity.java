/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2017-2020 Andy Scherzinger <info@andy-scherzinger>
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-FileCopyrightText: 2020 Chawki Chouib <chouibc@gmail.com>
 * SPDX-FileCopyrightText: 2018 Tobias Kaminsky <tobias@kaminsky.me>
 * SPDX-FileCopyrightText: 2017 Mario Danic <mario@lovelyhq.com>
 * SPDX-FileCopyrightText: 2017 Nextcloud GmbH
 * SPDX-FileCopyrightText: 2025 TSI-mc <surinder.kumar@t-systems.com>
 * SPDX-FileCopyrightText: 2026 Daniele Verducci <daniele.verducci@ichibi.eu
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.activity;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.webkit.URLUtil;
import android.widget.ImageView;

import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.request.transition.Transition;
import com.nextcloud.client.account.User;
import com.nextcloud.client.account.UserAccountManager;
import com.nextcloud.client.di.Injectable;
import com.nextcloud.client.preferences.AppPreferences;
import com.nextcloud.common.NextcloudClient;
import com.nextcloud.utils.GlideHelper;
import com.nextcloud.utils.extensions.BundleExtensionsKt;
import com.nextcloud.utils.extensions.NextcloudClientExtensionsKt;
import com.nextcloud.utils.extensions.RemoteUserExtensionsKt;
import com.nextcloud.utils.text.LinkFormatter;
import com.owncloud.android.R;
import com.owncloud.android.databinding.UserInfoLayoutBinding;
import com.owncloud.android.lib.common.OwnCloudAccount;
import com.owncloud.android.lib.common.OwnCloudClientFactory;
import com.owncloud.android.lib.common.accounts.AccountUtils;
import com.owncloud.android.lib.common.operations.RemoteOperationResult;
import com.owncloud.android.lib.common.utils.Log_OC;
import com.owncloud.android.ui.activity.drawer.DrawerActivity;
import com.owncloud.android.ui.adapter.UserInfoAdapter;
import com.owncloud.android.ui.dialog.AccountRemovalDialog;
import com.owncloud.android.ui.events.TokenPushEvent;
import com.owncloud.android.ui.navigation.model.ActionBarStyle;
import com.owncloud.android.utils.PushUtils;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.core.content.res.ResourcesCompat;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import kotlin.Unit;

/**
 * This Activity presents the user information.
 */
public class UserInfoActivity extends DrawerActivity implements Injectable {
    public static final String KEY_ACCOUNT = "ACCOUNT";

    private static final String TAG = UserInfoActivity.class.getSimpleName();
    public static final String KEY_USER_DATA = "USER_DATA";

    @Inject AppPreferences preferences;
    private float mCurrentAccountAvatarRadiusDimension;

    private com.nextcloud.android.lib.resources.users.model.User userInfo;
    private User user;
    private UserInfoLayoutBinding binding;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        Log_OC.v(TAG, "onCreate() start");
        super.onCreate(savedInstanceState);
        Bundle bundle = getIntent().getExtras();

        if (bundle == null) {
            finish();
            return;
        }

        user = BundleExtensionsKt.getParcelableArgument(bundle, KEY_ACCOUNT, User.class);
        if(user == null) {
            finish();
            return;
        }

        if (savedInstanceState != null && savedInstanceState.containsKey(KEY_USER_DATA)) {
            userInfo = readUserInfo(savedInstanceState);
        } else if (bundle.containsKey(KEY_ACCOUNT)) {
            userInfo = readUserInfo(bundle);
        }

        mCurrentAccountAvatarRadiusDimension = getResources().getDimension(R.dimen.user_icon_radius);

        binding = UserInfoLayoutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        showActionBar(ActionBarStyle.Plain);

        // set the back button from action bar
        ActionBar actionBar = getSupportActionBar();

        // check if is not null
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setDisplayShowHomeEnabled(true);
            viewThemeUtils.files.themeActionBar(this, actionBar);
        }

        populateUserInfoUi(userInfo);
        if (userInfo == null) {
            setMultiListLoadingMessage();
            fetchAndSetData();
        }

        setHeaderImage();
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        if (accountManager.getUser().equals(user)) {
            menu.findItem(R.id.action_open_account).setVisible(false);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.item_account, menu);

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        boolean retval = true;
        int itemId = item.getItemId();

        if (itemId == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
        } else if (itemId == R.id.action_open_account) {
            accountClicked(user);
        } else if (itemId == R.id.action_delete_account) {
            openAccountRemovalDialog(user, getSupportFragmentManager());
        } else {
            retval = super.onOptionsItemSelected(item);
        }

        return retval;
    }

    private void setMultiListLoadingMessage() {
        binding.userinfoList.setVisibility(View.GONE);
        binding.emptyList.emptyListView.setVisibility(View.GONE);
    }

    private void setErrorMessageForMultiList(String headline, String message, @DrawableRes int errorResource) {
        binding.emptyList.emptyListViewHeadline.setText(headline);
        binding.emptyList.emptyListViewText.setText(message);
        binding.emptyList.emptyListIcon.setImageResource(errorResource);

        binding.emptyList.emptyListView.setVisibility(View.VISIBLE);
        binding.emptyList.emptyListIcon.setVisibility(View.VISIBLE);
        binding.emptyList.emptyListViewText.setVisibility(View.VISIBLE);
        binding.userinfoList.setVisibility(View.GONE);
        binding.loadingContent.setVisibility(View.GONE);
    }

    private void setHeaderImage() {
        if (getStorageManager().getCapability(user.getAccountName()).getServerBackground() == null) {
            return;
        }

        ImageView backgroundImageView = findViewById(R.id.userinfo_background);
        if (backgroundImageView == null) {
            return;
        }

        String backgroundURL = getStorageManager().getCapability(user.getAccountName()).getServerBackground();
        if (backgroundURL == null) {
            return;
        }

        if (!URLUtil.isValidUrl(backgroundURL)) {
            final Drawable drawable = viewThemeUtils.platform.getPrimaryColorDrawable(backgroundImageView.getContext());
            backgroundImageView.setImageDrawable(drawable);
            return;
        }

        Target<Drawable> backgroundImageTarget = createBackgroundImageTarget(backgroundImageView);
        GlideHelper.INSTANCE.loadIntoTarget(this,
                                            accountManager.getCurrentOwnCloudAccount(),
                                            backgroundURL,
                                            backgroundImageTarget,
                                            R.drawable.background);
    }

    private Target<Drawable> createBackgroundImageTarget(ImageView backgroundImageView) {
        return new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                Drawable[] drawables = {
                    viewThemeUtils.platform.getPrimaryColorDrawable(backgroundImageView.getContext()),
                    resource
                };
                LayerDrawable layerDrawable = new LayerDrawable(drawables);
                backgroundImageView.setImageDrawable(layerDrawable);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                Drawable fallback = ResourcesCompat.getDrawable(backgroundImageView.getResources(), R.drawable.background, null);

                Drawable[] drawables = {
                    viewThemeUtils.platform.getPrimaryColorDrawable(backgroundImageView.getContext()),
                    fallback
                };
                LayerDrawable layerDrawable = new LayerDrawable(drawables);
                backgroundImageView.setImageDrawable(layerDrawable);
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {

            }
        };
    }


    private void populateUserInfoUi(com.nextcloud.android.lib.resources.users.model.User userInfo) {
        binding.userinfoUsername.setText(user.getAccountName());
        binding.userinfoIcon.setTag(user.getAccountName());
        avatarGenerator.setAccountAvatar(user,
                                         this,
                                         mCurrentAccountAvatarRadiusDimension,
                                         binding.userinfoIcon);

        if (userInfo != null && !TextUtils.isEmpty(userInfo.getDisplayName())) {
            binding.userinfoFullName.setText(userInfo.getDisplayName());
        } else {
            try {
                OwnCloudAccount oca = user.toOwnCloudAccount();
                binding.userinfoFullName.setText(oca.getDisplayName());
            } catch (Exception e) {
                Log_OC.w(TAG, "Account not found right after being read; using account name instead");
                binding.userinfoFullName.setText(UserAccountManager.getUsername(user));
            }
        }

        if (userInfo == null)
            return;

        if (TextUtils.isEmpty(userInfo.getPhone()) && TextUtils.isEmpty(userInfo.getEmail())
            && TextUtils.isEmpty(userInfo.getAddress()) && TextUtils.isEmpty(userInfo.getTwitter())
            && TextUtils.isEmpty(userInfo.getWebsite())) {
            binding.userinfoList.setVisibility(View.GONE);
            binding.loadingContent.setVisibility(View.GONE);

            setErrorMessageForMultiList(getString(R.string.userinfo_no_info_headline),
                                        getString(R.string.userinfo_no_info_text), R.drawable.ic_user_outline);
        } else {
            binding.loadingContent.setVisibility(View.VISIBLE);
            binding.emptyList.emptyListView.setVisibility(View.GONE);

            Map<Integer, LinkedList<UserInfoAdapter.UserInfoDetailsItem>> list = new HashMap<>();
            list.put(UserInfoAdapter.SECTION_USERINFO, createUserInfoDetails(userInfo));
            list.put(UserInfoAdapter.SECTION_GROUPS, createGroupInfoDetails(userInfo));
            binding.userinfoList.setAdapter(new UserInfoAdapter(this, list, viewThemeUtils));

            binding.loadingContent.setVisibility(View.GONE);
            binding.userinfoList.setVisibility(View.VISIBLE);
        }
    }

    private LinkedList<UserInfoAdapter.UserInfoDetailsItem> createUserInfoDetails(com.nextcloud.android.lib.resources.users.model.User userInfo) {
        LinkedList<UserInfoAdapter.UserInfoDetailsItem> result = new LinkedList<>();

        addToListIfNeeded(result, R.drawable.ic_phone, userInfo.getPhone(), R.string.user_info_phone);
        addToListIfNeeded(result, R.drawable.ic_email, userInfo.getEmail(), R.string.user_info_email);
        addToListIfNeeded(result, R.drawable.ic_map_marker, userInfo.getAddress(), R.string.user_info_address);
        addToListIfNeeded(result, R.drawable.ic_web, LinkFormatter.removeScheme(userInfo.getWebsite()),
                    R.string.user_info_website);
        addToListIfNeeded(result, R.drawable.ic_twitter, LinkFormatter.formatHandle(userInfo.getTwitter()),
                    R.string.user_info_twitter);

        return result;
    }

    private LinkedList<UserInfoAdapter.UserInfoDetailsItem> createGroupInfoDetails(com.nextcloud.android.lib.resources.users.model.User userInfo) {
        LinkedList<UserInfoAdapter.UserInfoDetailsItem> result = new LinkedList<>();

        final ArrayList<String> sortedGroups = new ArrayList<>(userInfo.getGroups());
        Collections.sort(sortedGroups);
        addToListIfNeeded(result, R.drawable.ic_group, String.join(", ", sortedGroups),
                          R.string.user_info_groups);

        return result;
    }

    private void addToListIfNeeded(List<UserInfoAdapter.UserInfoDetailsItem> info, @DrawableRes int icon, String text,
                                   @StringRes int contentDescriptionInt) {
        if (!TextUtils.isEmpty(text)) {
            info.add(new UserInfoAdapter.UserInfoDetailsItem(icon, text, getResources().getString(contentDescriptionInt)));
        }
    }

    public static void openAccountRemovalDialog(User user, FragmentManager fragmentManager) {
        AccountRemovalDialog dialog = AccountRemovalDialog.newInstance(user);
        dialog.show(fragmentManager, "dialog");
    }



    private void fetchAndSetData() {
        Thread t = new Thread(() -> {
            NextcloudClient nextcloudClient;

            try {
                nextcloudClient = OwnCloudClientFactory.createNextcloudClient(user,
                                                                              this);
            } catch (AccountUtils.AccountNotFoundException e) {
                Log_OC.e(this, "Error retrieving user info", e);
                return;
            }

            RemoteOperationResult<com.nextcloud.android.lib.resources.users.model.User> result =
                NextcloudClientExtensionsKt.getCurrentUserBlocking(nextcloudClient);

            if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                if (result.isSuccess() && result.getResultData() != null) {
                    userInfo = result.getResultData();

                    runOnUiThread(() -> populateUserInfoUi(userInfo));
                } else {
                    // show error
                    runOnUiThread(() -> setErrorMessageForMultiList(
                        getString(R.string.user_information_retrieval_error),
                        getString(R.string.user_information_retrieval_error_message),
                        R.drawable.ic_list_empty_error)
                                 );
                    Log_OC.d(TAG, result.getLogMessage(this));
                }
            }
        });

        t.start();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (userInfo != null) {
            outState.putString(KEY_USER_DATA, RemoteUserExtensionsKt.toJson(userInfo));
        }
    }

    @Nullable
    private static com.nextcloud.android.lib.resources.users.model.User readUserInfo(Bundle bundle) {
        String json = bundle.getString(KEY_USER_DATA);
        return json == null ? null : RemoteUserExtensionsKt.toRemoteUserOrNull(json);
    }

    @Subscribe(threadMode = ThreadMode.BACKGROUND)
    public void onMessageEvent(TokenPushEvent event) {
        PushUtils.pushRegistrationToServer(getUserAccountManager(), preferences.getPushToken());
    }

}
