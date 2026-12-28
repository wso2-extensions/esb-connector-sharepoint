/*
 *  Copyright (c) 2026, WSO2 LLC. (https://www.wso2.com).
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

import org.apache.synapse.MessageContext;
import org.apache.synapse.SynapseConstants;
import org.apache.synapse.SynapseException;
import org.apache.synapse.mediators.template.TemplateContext;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.Stack;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RestURLBuilderTest {

    private static final String URL_PATH = "uri.var.urlPath";
    private static final String URL_QUERY = "uri.var.urlQuery";

    /** Drive item templates, with the path expected for the default drive. */
    private static final String[][] DRIVE_OPERATIONS = {
            {"getRootChildren", "/sites/site1/drive/root/children"},
            {"getFolderChildren", "/sites/site1/drive/items/item1/children"},
            {"getDriveItemById", "/sites/site1/drive/items/item1"},
            {"createFolder", "/sites/site1/drive/items/root/children"},
            {"uploadFile", "/sites/site1/drive/items/root:/a.txt:/content"},
            {"updateFileContent", "/sites/site1/drive/items/item1/content"},
            {"updateFolder", "/sites/site1/drive/items/item1"},
            {"deleteDriveItem", "/sites/site1/drive/items/item1"},
    };

    private MessageContext messageContext;
    private TemplateContext templateContext;
    private RestURLBuilder builder;

    @Before
    public void setUp() {

        messageContext = mock(MessageContext.class);
        templateContext = mock(TemplateContext.class);
        Stack<TemplateContext> functionStack = new Stack<>();
        functionStack.push(templateContext);
        when(messageContext.getProperty(SynapseConstants.SYNAPSE__FUNCTION__STACK)).thenReturn(functionStack);
        builder = new RestURLBuilder();

        setParameter("siteId", "site1");
        setParameter("itemId", "item1");
        setParameter("parentItemId", "root");
        setParameter("fileName", "a.txt");
        setParameter("hostname", "contoso.sharepoint.com");
    }

    /** Existing integrations do not have the driveId parameter; they must keep using the default drive. */
    @Test
    public void usesDefaultDriveWhenDriveIdIsAbsentOrEmpty() throws Exception {

        for (String driveId : new String[]{null, ""}) {
            setParameter("driveId", driveId);
            for (String[] operation : DRIVE_OPERATIONS) {
                assertDrivePath(operation[0], operation[1]);
            }
        }
    }

    @Test
    public void usesGivenDriveWhenDriveIdIsSet() throws Exception {

        setParameter("driveId", "drive1");
        for (String[] operation : DRIVE_OPERATIONS) {
            assertDrivePath(operation[0], operation[1].replace("/drive/", "/drives/drive1/"));
        }
    }

    /** A drive ID must not be able to add path segments. */
    @Test
    public void encodesDriveId() throws Exception {

        setParameter("driveId", "b!a/../b?c");
        assertDrivePath("getRootChildren", "/sites/site1/drives/b%21a%2F..%2Fb%3Fc/root/children");
    }

    /** In a URL path '+' is a literal plus sign, so a space must be %20 and a '+' in the value must stay encoded. */
    @Test
    public void encodesSpaceInPathAsPercent20() throws Exception {

        setParameter("fileName", "a b+c.txt");
        assertDrivePath("uploadFile", "/sites/site1/drive/items/root:/a%20b%2Bc.txt:/content");
        setParameter("driveId", "d 1");
        assertDrivePath("getRootChildren", "/sites/site1/drives/d%201/root/children");
        assertSitePath("sites/My Site", "sites/My%20Site");
    }

    /** URL encoding does not change dots, so dot segments have to be rejected. */
    @Test
    public void rejectsDotSegmentAsDriveId() throws Exception {

        for (String driveId : new String[]{".", ".."}) {
            setParameter("driveId", driveId);
            setUpBuilderFromTemplate("getRootChildren");
            assertRejected("Mapping parameter 'driveId' is not valid.");
        }
    }

    /** The other templates set neither of the new properties; path and query must not change. */
    @Test
    public void keepsPathAndQueryWhenNewPropertiesAreNotSet() throws Exception {

        setParameter("listId", "a/b");
        setParameter("filter", "x y");
        builder.setOperationPath("/sites/{siteId}/lists/{listId}");
        builder.setPathParameters("siteId,listId");
        builder.setQueryParameters("filter,skip");
        builder.connect(messageContext);
        verify(messageContext).setProperty(URL_PATH, "/sites/site1/lists/a%2Fb");
        verify(messageContext).setProperty(URL_QUERY, "?filter=x+y");
    }

    @Test
    public void keepsSlashesOfSitePath() throws Exception {

        assertSitePath("sites/Engineering", "sites/Engineering");
        assertSitePath("/sites/Engineering/", "sites/Engineering");
        assertSitePath("sites/R&D?x#y", "sites/R%26D%3Fx%23y");
    }

    @Test
    public void rejectsInvalidSitePath() throws Exception {

        for (String sitePath : new String[]{"/", "//", "sites//Engineering", "sites/../Engineering", "..", "./sites"}) {
            assertSitePathRejected(sitePath, "Mapping parameter 'sitePath' is not a valid path.");
        }
    }

    @Test
    public void rejectsMissingSitePathOrHostname() throws Exception {

        assertSitePathRejected(null, "Mapping parameter 'sitePath' is not set.");
        assertSitePathRejected("", "Mapping parameter 'sitePath' is not set.");
        setParameter("hostname", null);
        assertSitePathRejected("sites/Engineering", "Mapping parameter 'hostname' is not set.");
    }

    /** With a send mediator the mediators after the operation do not run and the response variable is not set. */
    @Test
    public void everyOperationUsesCallMediator() throws Exception {

        File[] files = new File(getClass().getResource("/functions").toURI()).listFiles();
        for (File file : files) {
            if ("component.xml".equals(file.getName())) {
                continue;
            }
            Document template = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
            assertEquals(file.getName(), 1, template.getElementsByTagName("call").getLength());
            assertEquals(file.getName(), 0, template.getElementsByTagName("send").getLength());
        }
    }

    private void setParameter(String name, String value) {

        when(templateContext.getParameterValue(name)).thenReturn(value);
    }

    private void assertDrivePath(String operation, String expectedPath) throws Exception {

        setUpBuilderFromTemplate(operation);
        builder.connect(messageContext);
        verify(messageContext).setProperty(URL_PATH, expectedPath);
    }

    private void assertSitePath(String sitePath, String expectedPath) throws Exception {

        setUpSitePath(sitePath);
        builder.connect(messageContext);
        verify(messageContext).setProperty(URL_PATH, "/sites/contoso.sharepoint.com:/" + expectedPath);
    }

    private void assertSitePathRejected(String sitePath, String expectedMessage) throws Exception {

        setUpSitePath(sitePath);
        assertRejected(expectedMessage);
    }

    private void assertRejected(String expectedMessage) throws Exception {

        try {
            builder.connect(messageContext);
        } catch (SynapseException e) {
            String errorMessage = Constants.GENERAL_ERROR_MSG + expectedMessage;
            verify(messageContext).setProperty(Constants.PROPERTY_ERROR_CODE, Constants.ErrorCodes.INVALID_CONFIG);
            verify(messageContext).setProperty(Constants.PROPERTY_ERROR_MESSAGE, errorMessage);
            verify(messageContext, never()).setProperty(eq(URL_PATH), any());
            return;
        }
        fail("Expected the error: " + expectedMessage);
    }

    private void setUpSitePath(String sitePath) throws Exception {

        setParameter("sitePath", sitePath);
        setUpBuilderFromTemplate("getSiteByPath");
    }

    /**
     * Configures a new builder with the properties that the template of the operation sets, so that a mistake in the
     * template fails the test. Earlier calls are cleared, so that each case is checked on its own.
     */
    private void setUpBuilderFromTemplate(String operation) throws Exception {

        Document template;
        try (InputStream stream = getClass().getResourceAsStream("/functions/" + operation + ".xml")) {
            template = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream);
        }
        Set<String> declaredParameters = new HashSet<>();
        NodeList parameters = template.getElementsByTagName("parameter");
        for (int i = 0; i < parameters.getLength(); i++) {
            declaredParameters.add(((Element) parameters.item(i)).getAttribute("name"));
        }

        clearInvocations(messageContext);
        builder = new RestURLBuilder();
        NodeList properties = ((Element) template.getElementsByTagName("class").item(0))
                .getElementsByTagName("property");
        for (int i = 0; i < properties.getLength(); i++) {
            Element property = (Element) properties.item(i);
            String name = property.getAttribute("name");
            String value = property.getAttribute("value");
            if ("operationPath".equals(name)) {
                builder.setOperationPath(value);
                continue;
            }
            for (String parameter : value.split(",")) {
                assertTrue(operation + " does not declare " + parameter, declaredParameters.contains(parameter));
            }
            if ("pathParameters".equals(name)) {
                builder.setPathParameters(value);
            } else if ("driveParameter".equals(name)) {
                builder.setDriveParameter(value);
            } else if ("multiSegmentPathParameters".equals(name)) {
                builder.setMultiSegmentPathParameters(value);
            } else {
                fail(operation + " sets an unexpected property: " + name);
            }
        }
    }
}
