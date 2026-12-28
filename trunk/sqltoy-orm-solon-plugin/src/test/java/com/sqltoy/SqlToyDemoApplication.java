package com.sqltoy;

import java.io.IOException;
import java.math.BigDecimal;

import javax.sql.DataSource;

import org.noear.solon.Solon;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.solon.DbManager;

import com.sqltoy.helloworld.service.FruitOrderService;
import com.sqltoy.helloworld.vo.FruitOrderVO;

/**
 * Solon 演示应用启动入口
 */
public class SqlToyDemoApplication {
	public static void main(String[] args)
			throws IOException, ClassNotFoundException, InstantiationException, IllegalAccessException {
		Solon.start(SqlToyDemoApplication.class, args);

		FruitOrderService service = Solon.context().getBean(FruitOrderService.class);

		FruitOrderVO fruitOrderVO = new FruitOrderVO();
		fruitOrderVO.setFruitName("test");
		fruitOrderVO.setOrderMonth(1);
		fruitOrderVO.setSaleCount(new BigDecimal(2));
		fruitOrderVO.setSalePrice(new BigDecimal(1));
		fruitOrderVO.setTotalAmt(new BigDecimal(1));

//  Page<FruitOrderVO> page = service.searchFruitOrder(new Page(), fruitOrderVO);
//  System.out.println(page);

		SqlToyLazyDao dao = DbManager.getDao(Solon.context().getBean(DataSource.class));
		// FruitMapper fm =
		// DbManager.getMapper(Solon.context().getBean(DataSource.class),
		// FruitMapper.class);
		// System.out.println(fm.countOrder(null).getRows());
		/// FruitOrderVO fu = new FruitOrderVO();
		/// fu.setFruitName("test");
		// System.out.println(fm.countOrder1(fu).getRows());
//  MongoDatabase db=Aop.get(MongoDatabase.class);
//  //db.createCollection("fact_trans_details");
//  Document doc=new Document("_id", new Random().nextInt(100));
//  doc.append("transType","test123");
//
//  db.getCollection("fact_trans_details").insertOne(doc);
//
//  List li= dao.mongo().sql("sqltoy_mongo_find").names("transType").values("test").resultType(Map.class).find();
//  System.out.println(li);
	}
}
