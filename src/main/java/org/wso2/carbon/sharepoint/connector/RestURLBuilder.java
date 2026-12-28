/*
 *  Copyright (c) 2024, WSO2 LLC. (https://www.wso2.com).
 *
 *  WSO2 LLC. licenses this file to you under the Apache License,
 *  Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */

package org.wso2.carbon.sharepoint.connector;

import org.apache.commons.lang3.StringUtils;
import org.apache.synapse.MessageContext;
import org.wso2.carbon.connector.core.AbstractConnector;
import org.wso2.carbon.connector.core.ConnectException;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public class RestURLBuilder extends AbstractConnector {

    private static final String encoding = "UTF-8";
    private static final String URL_PATH = "uri.var.urlPath";
    private static final String URL_QUERY = "uri.var.urlQuery";
    private static final String DRIVE_PLACEHOLDER = "{drive}";
    private static final String DEFAULT_DRIVE_SEGMENT = "drive";
    private static final String DRIVES_SEGMENT = "drives/";
    private String operationPath = "";
    private String pathParameters = "";
    private String queryParameters = "";
    private String driveParameter = "";
    private String multiSegmentPathParameters = "";

    public String getOperationPath() {

        return operationPath;
    }

    public void setOperationPath(String operationPath) {

        this.operationPath = operationPath;
    }

    public String getPathParameters() {

        return pathParameters;
    }

    public void setPathParameters(String pathParameters) {

        this.pathParameters = pathParameters;
    }

    public String getQueryParameters() {

        return queryParameters;
    }

    public void setQueryParameters(String queryParameters) {

        this.queryParameters = queryParameters;
    }

    public String getDriveParameter() {

        return driveParameter;
    }

    /**
     * Sets the name of the template parameter that holds the drive ID. It resolves {@code {drive}} in the operation
     * path: to the given drive, or to the default drive of the site when the parameter has no value.
     */
    public void setDriveParameter(String driveParameter) {

        this.driveParameter = driveParameter;
    }

    public String getMultiSegmentPathParameters() {

        return multiSegmentPathParameters;
    }

    /**
     * Sets the comma-separated names of the template parameters whose value is a path. The '/' between the segments
     * is kept, unlike in {@code pathParameters}, where it is encoded.
     */
    public void setMultiSegmentPathParameters(String multiSegmentPathParameters) {

        this.multiSegmentPathParameters = multiSegmentPathParameters;
    }

    @Override
    public void connect(MessageContext messageContext) throws ConnectException {
        try {
            String urlPath = getOperationPath();
            if (StringUtils.isNotEmpty(this.driveParameter)) {
                String driveId = (String) getParameter(messageContext, getDriveParameter());
                if (isDotSegment(driveId)) {
                    handleInvalidConfig("Mapping parameter '" + getDriveParameter() + "' is not valid.",
                            messageContext);
                }
                String driveSegment = StringUtils.isNotEmpty(driveId)
                        ? DRIVES_SEGMENT + encodePathSegment(driveId) : DEFAULT_DRIVE_SEGMENT;
                urlPath = urlPath.replace(DRIVE_PLACEHOLDER, driveSegment);
            }

            if (StringUtils.isNotEmpty(this.pathParameters)) {
                String[] pathParameterList = getPathParameters().split(",");
                for (String pathParameter : pathParameterList) {
                    String paramValue = (String) getParameter(messageContext, pathParameter);
                    if (StringUtils.isNotEmpty(paramValue)) {
                        String encodedParamValue = encodePathSegment(paramValue);
                        urlPath = urlPath.replace("{" + pathParameter + "}", encodedParamValue);
                    } else {
                        String errorMessage = Constants.GENERAL_ERROR_MSG + "Mapping parameter '" + pathParameter + "' is not set.";
                        Utils.setErrorPropertiesToMessage(messageContext, Constants.ErrorCodes.INVALID_CONFIG, errorMessage);
                        handleException(errorMessage, messageContext);
                    }
                }
            }

            if (StringUtils.isNotEmpty(this.multiSegmentPathParameters)) {
                for (String pathParameter : getMultiSegmentPathParameters().split(",")) {
                    String paramValue = (String) getParameter(messageContext, pathParameter);
                    if (StringUtils.isEmpty(paramValue)) {
                        handleInvalidConfig("Mapping parameter '" + pathParameter + "' is not set.", messageContext);
                    }
                    urlPath = urlPath.replace("{" + pathParameter + "}",
                            encodePath(pathParameter, paramValue, messageContext));
                }
            }

            StringBuilder urlQueryBuilder = new StringBuilder();
            if (StringUtils.isNotEmpty(this.queryParameters)) {
                String[] queryParameterList = getQueryParameters().split(",");
                for (String queryParameter : queryParameterList) {
                    String paramValue = (String) getParameter(messageContext, queryParameter);
                    if (StringUtils.isNotEmpty(paramValue)) {
                        String encodedParamValue = URLEncoder.encode(paramValue, encoding);
                        urlQueryBuilder.append(queryParameter).append('=').append(encodedParamValue).append('&');
                    }
                }
            }

            String urlQuery = "";
            if (urlQueryBuilder.length() > 0) {
                urlQuery = "?" + urlQueryBuilder.substring(0, urlQueryBuilder.length() - 1);
            }

            messageContext.setProperty(URL_PATH, urlPath);
            messageContext.setProperty(URL_QUERY, urlQuery);
        } catch (UnsupportedEncodingException e) {
            String errorMessage = Constants.GENERAL_ERROR_MSG + "Error occurred while constructing the URL query.";
            Utils.setErrorPropertiesToMessage(messageContext, Constants.ErrorCodes.GENERAL_ERROR, errorMessage);
            handleException(errorMessage, messageContext);
        }
    }

    private String encodePath(String parameterName, String path, MessageContext messageContext)
            throws UnsupportedEncodingException {

        StringBuilder encodedPath = new StringBuilder();
        for (String segment : StringUtils.strip(path, "/").split("/")) {
            if (segment.isEmpty() || isDotSegment(segment)) {
                handleInvalidConfig("Mapping parameter '" + parameterName + "' is not a valid path.", messageContext);
            }
            if (encodedPath.length() > 0) {
                encodedPath.append('/');
            }
            encodedPath.append(encodePathSegment(segment));
        }
        return encodedPath.toString();
    }

    /**
     * {@link URLEncoder} writes a space as '+', which is a literal plus sign in a URL path. A '+' in the value is
     * already encoded as %2B at this point.
     */
    private String encodePathSegment(String value) throws UnsupportedEncodingException {

        return URLEncoder.encode(value, encoding).replace("+", "%20");
    }

    /**
     * URL encoding keeps dots, so a dot segment could move the request to another Graph resource.
     */
    private boolean isDotSegment(String segment) {

        return ".".equals(segment) || "..".equals(segment);
    }

    private void handleInvalidConfig(String message, MessageContext messageContext) {

        String errorMessage = Constants.GENERAL_ERROR_MSG + message;
        Utils.setErrorPropertiesToMessage(messageContext, Constants.ErrorCodes.INVALID_CONFIG, errorMessage);
        handleException(errorMessage, messageContext);
    }
}
