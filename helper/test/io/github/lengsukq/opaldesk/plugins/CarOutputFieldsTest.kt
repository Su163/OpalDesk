package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.ui.invalidCarOutputField
import org.junit.Assert.*
import org.junit.Test

class CarOutputFieldsTest {
    @Test fun validatedSameAcrossBothPanels() {
        for (value in listOf("320","1184","4096")) assertNull(invalidCarOutputField("resolution_width",value,true))
        for (value in listOf("319","355","0","4098","+500","")) assertNotNull(invalidCarOutputField("resolution_width",value,true))
        for (value in listOf("240","994","2160")) assertNull(invalidCarOutputField("resolution_height",value,false))
        for (value in listOf("238","777","2162","hello")) assertNotNull(invalidCarOutputField("resolution_height",value,false))
        for (value in listOf("0","80","175","640")) assertNull(invalidCarOutputField("resolution_dpi",value,false))
        for (value in listOf("","1","72","79","641","-50","6.0")) assertNotNull(invalidCarOutputField("resolution_dpi",value,false))
        assertNull(invalidCarOutputField("other","bad",true))
    }
}
