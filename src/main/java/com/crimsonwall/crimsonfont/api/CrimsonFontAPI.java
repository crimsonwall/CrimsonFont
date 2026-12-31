/*
 * CrimsonFont - replaces the fonts of proxied websites in ZAP.
 *
 * Renico Koen / Crimson Wall / 2026.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.crimsonwall.crimsonfont.api;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.ExtensionCrimsonFont.Preset;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourceProbe;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.sf.json.JSONObject;
import org.zaproxy.zap.extension.api.ApiAction;
import org.zaproxy.zap.extension.api.ApiException;
import org.zaproxy.zap.extension.api.ApiImplementor;
import org.zaproxy.zap.extension.api.ApiResponse;
import org.zaproxy.zap.extension.api.ApiResponseElement;
import org.zaproxy.zap.extension.api.ApiResponseList;
import org.zaproxy.zap.extension.api.ApiResponseSet;
import org.zaproxy.zap.extension.api.ApiView;

/** ZAP API for CrimsonFont: status, log, presets, configuration actions and source testing. */
public class CrimsonFontAPI extends ApiImplementor {

    private static final String PREFIX = "crimsonfont";

    private static final String VIEW_STATUS = "status";
    private static final String VIEW_LOG = "log";
    private static final String VIEW_PRESETS = "presets";

    private static final String ACTION_SET_ENABLED = "setEnabled";
    private static final String ACTION_SET_FONT = "setFont";
    private static final String ACTION_SET_CSP_MODE = "setCspMode";
    private static final String ACTION_SET_OPTION = "setOption";
    private static final String ACTION_CLEAR_LOG = "clearLog";
    private static final String ACTION_TEST_SOURCE = "testSource";

    private static final String PARAM_ENABLED = "enabled";
    private static final String PARAM_FAMILY = "family";
    private static final String PARAM_FALLBACK = "fallbackFamily";
    private static final String PARAM_SOURCE_URL = "sourceUrl";
    private static final String PARAM_SOURCE_TYPE = "sourceType";
    private static final String PARAM_MODE = "mode";
    private static final String PARAM_NAME = "name";
    private static final String PARAM_VALUE = "value";

    private final ExtensionCrimsonFont extension;

    /** Creates the API implementation. */
    public CrimsonFontAPI(ExtensionCrimsonFont extension) {
        this.extension = extension;
        addApiView(new ApiView(VIEW_STATUS));
        addApiView(new ApiView(VIEW_LOG));
        addApiView(new ApiView(VIEW_PRESETS));
        addApiAction(new ApiAction(ACTION_SET_ENABLED, new String[] {PARAM_ENABLED}));
        addApiAction(
                new ApiAction(
                        ACTION_SET_FONT,
                        new String[] {PARAM_FAMILY},
                        new String[] {PARAM_SOURCE_URL, PARAM_SOURCE_TYPE}));
        addApiAction(new ApiAction(ACTION_SET_CSP_MODE, new String[] {PARAM_MODE}));
        addApiAction(new ApiAction(ACTION_SET_OPTION, new String[] {PARAM_NAME, PARAM_VALUE}));
        addApiAction(new ApiAction(ACTION_CLEAR_LOG));
        addApiAction(new ApiAction(ACTION_TEST_SOURCE));
    }

    @Override
    public String getPrefix() {
        return PREFIX;
    }

    @Override
    public ApiResponse handleApiView(String name, JSONObject params) throws ApiException {
        switch (name) {
            case VIEW_STATUS:
                return statusResponse();
            case VIEW_LOG:
                return logResponse();
            case VIEW_PRESETS:
                return presetsResponse();
            default:
                throw new ApiException(ApiException.Type.BAD_VIEW);
        }
    }

    @Override
    public ApiResponse handleApiAction(String name, JSONObject params) throws ApiException {
        CrimsonFontParam param = extension.getParam();
        if (param == null) {
            throw new ApiException(ApiException.Type.INTERNAL_ERROR, "Crimson Font is not loaded");
        }
        switch (name) {
            case ACTION_SET_ENABLED: {
                boolean enabled = params.has(PARAM_ENABLED) && params.getBoolean(PARAM_ENABLED);
                param.setEnabled(enabled);
                extension.applyConfig();
                return ApiResponseElement.OK;
            }
            case ACTION_SET_FONT: {
                String family = params.optString(PARAM_FAMILY, "");
                if (!FontInjector.isValidFamily(family)) {
                    throw new ApiException(
                            ApiException.Type.ILLEGAL_PARAMETER, "Invalid font family: " + family);
                }
                param.setFamily(family.trim());
                SourceType requestedType =
                        params.has(PARAM_SOURCE_TYPE)
                                ? parseEnum(
                                        SourceType.class, params.optString(PARAM_SOURCE_TYPE, ""))
                                : null;
                if (requestedType == SourceType.LOCAL_FILE) {
                    String source =
                            params.has(PARAM_SOURCE_URL)
                                    ? params.optString(PARAM_SOURCE_URL, "").trim()
                                    : param.getSourceUrl();
                    if (!FontInjector.isValidLocalFontPath(source)) {
                        throw new ApiException(
                                ApiException.Type.ILLEGAL_PARAMETER,
                                "Invalid local font path: " + source);
                    }
                    param.setSourceType(SourceType.LOCAL_FILE);
                    param.setSourceUrl(source);
                } else if (params.has(PARAM_SOURCE_URL)) {
                    String sourceUrl = params.optString(PARAM_SOURCE_URL, "");
                    if (!FontInjector.isValidSourceUrl(sourceUrl)) {
                        throw new ApiException(
                                ApiException.Type.ILLEGAL_PARAMETER,
                                "Invalid source URL: " + sourceUrl);
                    }
                    if (requestedType != null) {
                        param.setSourceType(requestedType);
                    }
                    param.setSourceUrl(sourceUrl.trim());
                    if (requestedType != null) {
                        param.setSourceType(requestedType);
                    }
                } else if (requestedType == SourceType.BUILTIN) {
                    param.setSourceType(SourceType.BUILTIN);
                    param.setSourceUrl(CrimsonFontSettings.BUILTIN_SOURCE);
                } else if (requestedType == SourceType.LOCAL) {
                    param.setSourceType(SourceType.LOCAL);
                    param.setSourceUrl("");
                } else if (requestedType != null) {
                    param.setSourceType(requestedType);
                }
                extension.applyConfig();
                return ApiResponseElement.OK;
            }
            case ACTION_SET_CSP_MODE: {
                param.setCspMode(parseEnum(CspMode.class, params.optString(PARAM_MODE, "")));
                extension.applyConfig();
                return ApiResponseElement.OK;
            }
            case ACTION_SET_OPTION: {
                String optionName = params.optString(PARAM_NAME, "").trim().toLowerCase(Locale.ROOT);
                String value = params.optString(PARAM_VALUE, "");
                applyOption(param, optionName, value);
                extension.applyConfig();
                return ApiResponseElement.OK;
            }
            case ACTION_CLEAR_LOG:
                extension.getModificationLog().clear();
                return ApiResponseElement.OK;
            case ACTION_TEST_SOURCE:
                return testSourceResponse();
            default:
                throw new ApiException(ApiException.Type.BAD_ACTION);
        }
    }

    private void applyOption(CrimsonFontParam param, String name, String value) throws ApiException {
        switch (name) {
            case "enabled":
                param.setEnabled(parseBoolean(value));
                break;
            case "family":
                if (!FontInjector.isValidFamily(value)) {
                    throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Invalid family");
                }
                param.setFamily(value.trim());
                break;
            case "fallbackfamily":
            case "fallback":
                if (!FontInjector.isValidFallback(value)) {
                    throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Invalid fallback family");
                }
                param.setFallbackFamily(value.trim());
                break;
            case "sourceurl":
            case "source":
                if (param.getSourceType() == SourceType.LOCAL_FILE) {
                    if (!FontInjector.isValidLocalFontPath(value)) {
                        throw new ApiException(
                                ApiException.Type.ILLEGAL_PARAMETER, "Invalid local font path");
                    }
                } else if (!FontInjector.isValidSourceUrl(value)) {
                    throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Invalid source URL");
                }
                param.setSourceUrl(value.trim());
                break;
            case "sourcetype":
                param.setSourceType(parseEnum(SourceType.class, value));
                break;
            case "cspmode":
                param.setCspMode(parseEnum(CspMode.class, value));
                break;
            case "networkfontreplacement":
                param.setNetworkFontReplacement(parseBoolean(value));
                break;
            case "injectscript":
                param.setInjectScript(parseBoolean(value));
                break;
            case "revealhiddentext":
                param.setRevealHiddenText(parseBoolean(value));
                break;
            case "resettypography":
                param.setResetTypography(parseBoolean(value));
                break;
            case "preserveiconfonts":
                param.setPreserveIconFonts(parseBoolean(value));
                break;
            case "iconselectors":
                param.setIconSelectors(value);
                break;
            case "skipattachments":
                param.setSkipAttachments(parseBoolean(value));
                break;
            case "scopemode":
                param.setScopeMode(parseEnum(ScopeMode.class, value));
                break;
            case "excludepatterns":
                if (!FontInjector.isValidExcludePatterns(value)) {
                    throw new ApiException(
                            ApiException.Type.ILLEGAL_PARAMETER, "Invalid exclude pattern");
                }
                param.setExcludePatterns(value);
                break;
            case "fontweight":
                if (!FontInjector.isValidWeight(value)) {
                    throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Invalid font weight");
                }
                param.setFontWeight(value);
                break;
            case "fontstyle":
                if (!FontInjector.isValidStyle(value)) {
                    throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Invalid font style");
                }
                param.setFontStyle(value);
                break;
            case "blockremotefontrequests":
                param.setBlockRemoteFontRequests(parseBoolean(value));
                break;
            case "securityaudit":
                param.setSecurityAudit(parseBoolean(value));
                break;
            default:
                throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Unknown option: " + name);
        }
    }

    private static boolean parseBoolean(String value) throws ApiException {
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new ApiException(ApiException.Type.ILLEGAL_PARAMETER, "Expected true or false: " + value);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value) throws ApiException {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new ApiException(
                    ApiException.Type.ILLEGAL_PARAMETER,
                    "Invalid " + type.getSimpleName() + ": " + value);
        }
    }

    private ApiResponse statusResponse() {
        CrimsonFontSettings settings =
                extension.getSettings() == null
                        ? CrimsonFontSettings.defaults()
                        : extension.getSettings();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("enabled", Boolean.toString(settings.enabled()));
        fields.put("family", settings.family());
        fields.put("fallbackFamily", settings.fallbackFamily());
        fields.put("sourceUrl", settings.sourceUrl());
        fields.put("sourceType", settings.sourceType().name());
        fields.put("cspMode", settings.cspMode().name());
        fields.put("networkFontReplacement", Boolean.toString(settings.networkFontReplacement()));
        fields.put("injectScript", Boolean.toString(settings.injectScript()));
        fields.put("revealHiddenText", Boolean.toString(settings.revealHiddenText()));
        fields.put("resetTypography", Boolean.toString(settings.resetTypography()));
        fields.put("preserveIconFonts", Boolean.toString(settings.preserveIconFonts()));
        fields.put("iconSelectors", settings.iconSelectors());
        fields.put("skipAttachments", Boolean.toString(settings.skipAttachments()));
        fields.put("scopeMode", settings.scopeMode().name());
        fields.put("excludePatterns", settings.excludePatterns());
        fields.put("fontWeight", settings.fontWeight());
        fields.put("fontStyle", settings.fontStyle());
        fields.put("blockRemoteFontRequests", Boolean.toString(settings.blockRemoteFontRequests()));
        fields.put("securityAudit", Boolean.toString(settings.securityAudit()));
        ModificationLog log = extension.getModificationLog();
        int modified = 0;
        int skipped = 0;
        int errors = 0;
        int findings = 0;
        if (log != null) {
            for (ModificationLog.Entry entry : log.entries()) {
                switch (entry.outcome()) {
                    case MODIFIED:
                        modified++;
                        break;
                    case SKIPPED:
                        skipped++;
                        break;
                    case FINDING:
                        findings++;
                        break;
                    case ERROR:
                        errors++;
                        break;
                    default:
                        break;
                }
            }
        }
        fields.put("modified", Integer.toString(modified));
        fields.put("skipped", Integer.toString(skipped));
        fields.put("errors", Integer.toString(errors));
        fields.put("findings", Integer.toString(findings));
        return new ApiResponseSet<>("status", fields);
    }

    private ApiResponse logResponse() {
        ApiResponseList list = new ApiResponseList(VIEW_LOG);
        ModificationLog log = extension.getModificationLog();
        if (log != null) {
            for (ModificationLog.Entry entry : log.entries()) {
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("time", entry.time().toString());
                fields.put("outcome", entry.outcome().name());
                fields.put("reason", entry.reason());
                fields.put("uri", entry.uri());
                fields.put("detail", entry.detail());
                fields.put("bytesBefore", Integer.toString(entry.bytesBefore()));
                fields.put("bytesAfter", Integer.toString(entry.bytesAfter()));
                list.addItem(new ApiResponseSet<>("entry", fields));
            }
        }
        return list;
    }

    private ApiResponse presetsResponse() {
        ApiResponseList list = new ApiResponseList(VIEW_PRESETS);
        for (Preset preset : extension.getPresets()) {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("id", preset.id());
            fields.put("name", preset.displayName());
            fields.put("family", preset.family());
            fields.put("sourceUrl", preset.sourceUrl());
            fields.put("sourceType", preset.sourceType().name());
            list.addItem(new ApiResponseSet<>("preset", fields));
        }
        return list;
    }

    private ApiResponse testSourceResponse() {
        CrimsonFontSettings settings =
                extension.getSettings() == null
                        ? CrimsonFontSettings.defaults()
                        : extension.getSettings();
        SourceProbe probe = extension.testSource(settings);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("ok", Boolean.toString(probe.ok()));
        fields.put("httpStatus", Integer.toString(probe.httpStatus()));
        fields.put("contentType", probe.contentType());
        fields.put("cors", probe.cors());
        fields.put("size", Long.toString(probe.size()));
        fields.put("detectedFamily", probe.detectedFamily());
        fields.put("message", probe.message());
        return new ApiResponseSet<>("source", fields);
    }
}
