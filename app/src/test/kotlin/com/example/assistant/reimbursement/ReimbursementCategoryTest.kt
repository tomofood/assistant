package com.example.assistant.reimbursement

import org.junit.Assert.assertEquals
import org.junit.Test

class ReimbursementCategoryTest {
  @Test
  fun `内置三项固定且不可删`() {
    assertEquals(listOf("交通运输", "餐饮", "其他"), ReimbursementCategory.BUILT_IN)
  }

  @Test
  fun `12306 车票归交通`() {
    assertEquals("交通运输", ReimbursementCategory.guess("车票：南昌西-安庆"))
  }

  @Test
  fun `两种客运服务费都归交通`() {
    assertEquals("交通运输", ReimbursementCategory.guess("*运输服务*客运服务费"))
    assertEquals("交通运输", ReimbursementCategory.guess("*交通运输服务*客运服务费"))
  }

  @Test
  fun `滴滴与打车归交通`() {
    assertEquals("交通运输", ReimbursementCategory.guess("*运输服务*滴滴出行"))
    assertEquals("交通运输", ReimbursementCategory.guess("网约车行程"))
  }

  @Test
  fun `餐饮与配送归餐饮`() {
    assertEquals("餐饮", ReimbursementCategory.guess("*生产生活服务*餐饮费"))
    assertEquals("餐饮", ReimbursementCategory.guess("*生产生活服务*餐饮服务"))
    assertEquals("餐饮", ReimbursementCategory.guess("*生产生活服务*配送服务费"))
  }

  @Test
  fun `交通优先于餐饮`() {
    assertEquals("交通运输", ReimbursementCategory.guess("车票：南昌西-安庆（含餐饮）"))
  }

  @Test
  fun `通用服务费与空项目落其他`() {
    assertEquals("其他", ReimbursementCategory.guess("*生产生活服务*服务费"))
    assertEquals("其他", ReimbursementCategory.guess(null))
    assertEquals("其他", ReimbursementCategory.guess("   "))
  }
}
